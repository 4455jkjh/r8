// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.dex.distribution;

import static com.google.common.base.Predicates.not;

import com.android.tools.r8.dex.VirtualFile;
import com.android.tools.r8.dex.VirtualFile.VirtualFileIndexedItemCollection;
import com.android.tools.r8.dex.distribution.ExpandedClassItems.ExpandedItemCollector;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexClass;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.ir.conversion.LensCodeRewriterUtils;
import com.android.tools.r8.threading.TaskCollection;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.internal.ListUtils;
import com.android.tools.r8.utils.timing.Timing;
import com.google.common.base.Predicate;
import com.google.common.collect.Iterables;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;

/**
 * Refines an initial class-to-{@link VirtualFile} assignment by moving classes across DEX files to
 * reduce duplicated indexed items (strings, types, fields, methods, protos, call sites, and method
 * handles).
 *
 * <p>Startup and non-startup DEX partitions are refined independently:
 *
 * <ol>
 *   <li>Initialization sorts each file's classes in deterministic DexType order, expands each
 *       class's transitive DEX references once into {@link ExpandedClassItems}, and computes
 *       per-file item reference counts in parallel.
 *   <li>Each refinement pass concurrently screens active classes across files for beneficial moves
 *       ({@code refCount == 1} savings in source vs {@code refCount == 0} cost in target), orders
 *       candidate classes by descending exclusive item savings, and applies moves with live
 *       reference-count updates and immediate neighbor/type cascade. Small or two-file passes run
 *       sequentially in place, while larger multi-file passes process bounded waves with parallel
 *       target selection, cascade evaluation, and concurrent per-(file, item-kind) reference-count
 *       updates.
 * </ol>
 */
public class DexDistributionRefinement {

  // Number of classes processed per parallel expansion task during initialization.
  private static final int EXPAND_BUCKET_SIZE = 512;
  // Number of candidate classes evaluated per parallel target-search task.
  private static final int TARGET_FILE_BUCKET_SIZE = 32;
  // Maximum candidate count for sequential in-place move application before switching to waves.
  // Lowering this (e.g., to 128) yields no consistent build-speed gain on small/medium apps
  // because wave dispatch/update overhead offsets parallelism on a few hundred candidates, while
  // batching moves reduces live cascade precision (e.g., hurting Tivi at default settings and
  // losing ~12 KB on Signal with 7% legroom). Large multi-file apps exceed 1,024 candidates on
  // every pass and always use waves.
  private static final int SEQUENTIAL_CANDIDATE_THRESHOLD = 1024;
  // Number of primary candidates processed per wave on large multi-file passes.
  private static final int WAVE_SIZE = 512;

  private final AppView<?> appView;
  private final InternalOptions options;
  private final VirtualFileCycler cycler;
  private final boolean enableContainerDex;

  // Per-file state across refinement passes for each VirtualFile in the partition: cached 64K
  // section limits and whether the file remains non-empty (active).
  private final List<FileRefinementState> fileStates;
  // Expanded classes across all files in deterministic (file, DexType) order.
  private List<ClassRefinementState> classes;
  // Maps each program DexType in the partition to its ClassRefinementState.
  private Map<DexType, ClassRefinementState> typeToClass;

  private DexDistributionRefinement(
      AppView<?> appView,
      VirtualFileCycler cycler,
      List<VirtualFile> filesSubjectToRefinement,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    assert filesSubjectToRefinement.size() > 1;
    this.appView = appView;
    this.options = appView.options();
    this.cycler = cycler;
    this.enableContainerDex = options.enableContainerDex();
    this.fileStates = ListUtils.map(filesSubjectToRefinement, FileRefinementState::new);
    initialize(executorService, timing);
  }

  public static void run(
      AppView<?> appView, VirtualFileCycler cycler, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    if (appView.testing().enableClassToDexDistributionRefinement(appView.options())) {
      runOnPartition(appView, cycler, VirtualFile::isStartup, executorService, timing);
      runOnPartition(appView, cycler, not(VirtualFile::isStartup), executorService, timing);
    }
  }

  private static void runOnPartition(
      AppView<?> appView,
      VirtualFileCycler cycler,
      Predicate<VirtualFile> predicate,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    List<VirtualFile> filesSubjectToRefinement =
        ListUtils.filter(
            cycler.getFilesForDistribution(),
            file ->
                !file.isEmpty()
                    && predicate.test(file)
                    && appView
                        .testing()
                        .enableClassToDexDistributionRefinement(appView.options(), file));
    if (filesSubjectToRefinement.size() > 1) {
      timing.begin("Dex distribution refinement");
      new DexDistributionRefinement(
              appView, cycler, filesSubjectToRefinement, executorService, timing)
          .internalRun(executorService, timing);
      timing.end();
    }
  }

  private void initialize(ExecutorService executorService, Timing timing)
      throws ExecutionException {
    timing.begin("Initialize");

    // Sort classes in each virtual file by DexType for deterministic candidate evaluation and
    // moves.
    List<DexProgramClass> allClasses = new ArrayList<>();
    for (FileRefinementState state : fileStates) {
      allClasses.addAll(
          ListUtils.sort(state.file.classes(), Comparator.comparing(DexClass::getType)));
    }

    // Expand each class's transitive DEX references into compact ExpandedClassItems.
    List<ExpandedClassItems> expanded = expandItemsConcurrently(allClasses, executorService);

    classes = new ArrayList<>(expanded.size());
    typeToClass = new IdentityHashMap<>(expanded.size());
    Map<FileRefinementState, List<ClassRefinementState>> classesByFile = new LinkedHashMap<>();
    int offset = 0;
    for (FileRefinementState state : fileStates) {
      int size = state.file.classes().size();
      List<ClassRefinementState> fileClasses = new ArrayList<>(size);
      for (int j = 0; j < size; j++) {
        ClassRefinementState clazz =
            new ClassRefinementState(offset + j, expanded.get(offset + j), state);
        fileClasses.add(clazz);
        typeToClass.put(clazz.getType(), clazz);
      }
      classes.addAll(fileClasses);
      classesByFile.put(state, fileClasses);
      offset += size;
    }

    // Concurrently compute initial reference counters for each virtual file. Each (file, item-kind)
    // pair owns a separate Reference2IntOpenHashMap, so all tasks update disjoint maps without
    // synchronization.
    computeReferenceCountersConcurrently(classesByFile, executorService);

    timing.end();
  }

  private List<ExpandedClassItems> expandItemsConcurrently(
      List<DexProgramClass> allClasses, ExecutorService executorService) throws ExecutionException {
    LensCodeRewriterUtils rewriter = new LensCodeRewriterUtils(appView, true);
    return processListBucketsConcurrently(
        allClasses,
        EXPAND_BUCKET_SIZE,
        executorService,
        bucket -> {
          ExpandedItemCollector collector = new ExpandedItemCollector(appView);
          List<ExpandedClassItems> result = new ArrayList<>(bucket.size());
          for (DexProgramClass clazz : bucket) {
            result.add(collector.expand(clazz, rewriter));
          }
          return result;
        });
  }

  private void computeReferenceCountersConcurrently(
      Map<FileRefinementState, List<ClassRefinementState>> classesByFile,
      ExecutorService executorService)
      throws ExecutionException {
    TaskCollection<Void> taskCollection =
        new TaskCollection<>(options, executorService, fileStates.size() * 7);
    for (Map.Entry<FileRefinementState, List<ClassRefinementState>> entry :
        classesByFile.entrySet()) {
      List<ClassRefinementState> fileClasses = entry.getValue();
      VirtualFileIndexedItemCollection items = entry.getKey().file.indexedItems;
      submitCountReferencesTask(taskCollection, items.callSites, fileClasses, e -> e.callSites);
      submitCountReferencesTask(taskCollection, items.fields, fileClasses, e -> e.fields);
      submitCountReferencesTask(taskCollection, items.methods, fileClasses, e -> e.methods);
      submitCountReferencesTask(
          taskCollection, items.methodHandles, fileClasses, e -> e.methodHandles);
      submitCountReferencesTask(taskCollection, items.protos, fileClasses, e -> e.protos);
      submitCountReferencesTask(taskCollection, items.strings, fileClasses, e -> e.strings);
      submitCountReferencesTask(taskCollection, items.types, fileClasses, e -> e.types);
    }
    taskCollection.await();
  }

  private <T> void submitCountReferencesTask(
      TaskCollection<Void> tasks,
      Reference2IntOpenHashMap<T> map,
      List<ClassRefinementState> fileClasses,
      Function<ExpandedClassItems, T[]> itemsGetter)
      throws ExecutionException {
    tasks.submit(
        () -> {
          for (ClassRefinementState clazz : fileClasses) {
            incrementReferenceCounters(map, itemsGetter.apply(clazz.items));
          }
        });
  }

  private static <T> void incrementReferenceCounters(Reference2IntOpenHashMap<T> map, T[] array) {
    for (T item : array) {
      map.addTo(item, 1);
    }
  }

  private static <T> void decrementReferenceCounters(Reference2IntOpenHashMap<T> map, T[] array) {
    for (T item : array) {
      int prev = map.addTo(item, -1);
      assert prev >= 1;
      if (prev == 1) {
        map.removeInt(item);
      }
    }
  }

  private void internalRun(ExecutorService executorService, Timing timing)
      throws ExecutionException {
    // Run refinement.
    int passes = appView.testing().classToDexDistributionRefinementPasses;
    runPasses(passes, executorService, timing);

    // Fixup empty files.
    if (Iterables.any(fileStates, FileRefinementState::isEmpty)) {
      cycler.removeEmptyFilesAndRenumber();
    }
  }

  // Runs up to `passes` global refinement passes. Each pass screens all active classes in parallel
  // against the initial pass snapshot, sorts candidates by descending savings, and applies moves
  // with live reference-count updates and immediate neighbor/type cascade.
  private void runPasses(int passes, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    for (int pass = 0; pass < passes; pass++) {
      boolean changed;
      try (Timing t = timing.begin(pass, p -> "Pass " + p)) {
        changed = runPass(executorService, timing);
      }
      if (!changed) {
        break;
      }
    }
  }

  private boolean runPass(ExecutorService executorService, Timing timing)
      throws ExecutionException {
    // Phase 1: Concurrently screen active classes for those with at least one beneficial target
    // file against the initial pass snapshot.
    List<ClassMoveCandidate> candidates;
    try (Timing t1 = timing.begin("Compute target files")) {
      candidates =
          processListBucketsConcurrently(
              classes,
              TARGET_FILE_BUCKET_SIZE,
              executorService,
              bucket -> {
                Timing threadTiming = timing.createThreadTiming("Compute target files", options);
                List<ClassMoveCandidate> bucketCandidates = new ArrayList<>();
                for (ClassRefinementState clazz : bucket) {
                  FileRefinementState sourceState = clazz.file;
                  int savings = countItemsWithReferenceCountOne(clazz.items, sourceState);
                  if (hasBeneficialTargetForClass(clazz.items, sourceState, savings)) {
                    bucketCandidates.add(new ClassMoveCandidate(clazz, sourceState, savings));
                  }
                }
                threadTiming.end().notifyThreadTimingFinished();
                return bucketCandidates;
              });
    }

    // Phase 2: Order candidates by descending exclusive savings and apply moves with live
    // reference-count updates and immediate neighbor/type cascade.
    boolean changed;
    try (Timing t2 = timing.begin("Move classes to target files")) {
      candidates.sort(Comparator.comparingInt((ClassMoveCandidate c) -> c.savings).reversed());
      if (candidates.size() <= SEQUENTIAL_CANDIDATE_THRESHOLD || fileStates.size() == 2) {
        changed = applyMovesSequentially(candidates);
      } else {
        changed = applyMovesInWaves(candidates, executorService);
      }
    }

    for (FileRefinementState state : fileStates) {
      if (state.active && state.isEmpty()) {
        state.active = false;
      }
    }
    return changed;
  }

  private <T, R> List<R> processListBucketsConcurrently(
      List<T> items,
      int bucketSize,
      ExecutorService executorService,
      Function<List<T>, List<R>> bucketProcessor)
      throws ExecutionException {
    if (items.isEmpty()) {
      return new ArrayList<>();
    }
    if (items.size() <= bucketSize || options.getThreadingModule().isSingleThreaded()) {
      return bucketProcessor.apply(items);
    }
    int numBuckets = (items.size() + bucketSize - 1) / bucketSize;
    TaskCollection<List<R>> tasks = new TaskCollection<>(options, executorService, numBuckets);
    for (int start = 0; start < items.size(); start += bucketSize) {
      List<T> bucket = items.subList(start, Math.min(items.size(), start + bucketSize));
      tasks.submit(() -> bucketProcessor.apply(bucket));
    }
    List<R> results = new ArrayList<>();
    tasks.await(results::addAll);
    return results;
  }

  private boolean applyMovesSequentially(List<ClassMoveCandidate> candidates) {
    boolean changed = false;
    for (ClassMoveCandidate candidate : candidates) {
      FileRefinementState sourceState = candidate.clazz.file;
      if (tryMoveSingleClass(candidate.clazz)) {
        changed = true;
        cascadeFromMovedClass(candidate.clazz, sourceState);
      }
    }
    return changed;
  }

  // Processes large candidate sets in bounded waves so target evaluation, cascade evaluation, and
  // reference-counter map updates run concurrently while preserving 64K section limits.
  private boolean applyMovesInWaves(
      List<ClassMoveCandidate> candidates, ExecutorService executorService)
      throws ExecutionException {
    boolean changed = false;
    for (int waveStart = 0; waveStart < candidates.size(); waveStart += WAVE_SIZE) {
      List<ClassMoveCandidate> wave =
          candidates.subList(waveStart, Math.min(candidates.size(), waveStart + WAVE_SIZE));
      List<ClassMove> waveMoves = evaluateWaveConcurrently(wave, executorService);
      List<ClassMove> committedMoves = commitAndApplyWave(waveMoves, executorService);
      if (!committedMoves.isEmpty()) {
        changed = true;
        List<CascadeCandidate> cascadeCandidates = collectWaveCascadeCandidates(committedMoves);
        if (!cascadeCandidates.isEmpty()) {
          List<ClassMove> cascadeMoves =
              evaluateCascadeConcurrently(cascadeCandidates, executorService);
          commitAndApplyWave(cascadeMoves, executorService);
        }
      }
    }
    return changed;
  }

  private List<ClassMove> evaluateWaveConcurrently(
      List<ClassMoveCandidate> wave, ExecutorService executorService) throws ExecutionException {
    return processListBucketsConcurrently(
        wave,
        TARGET_FILE_BUCKET_SIZE,
        executorService,
        bucket -> {
          List<ClassMove> moves = new ArrayList<>();
          for (ClassMoveCandidate candidate : bucket) {
            ClassRefinementState clazz = candidate.clazz;
            FileRefinementState sourceState = clazz.file;
            if (sourceState != candidate.initialFile) {
              continue;
            }
            int savings = countItemsWithReferenceCountOne(clazz.items, sourceState);
            // Evaluate the best target against live reference counts and file capacities (Phase 1
            // only screened against the initial pass snapshot without retaining target files).
            FileRefinementState targetState =
                savings >= 1 ? findBestTargetForClass(clazz.items, sourceState, savings) : null;
            if (targetState != null) {
              moves.add(new ClassMove(clazz, sourceState, targetState));
            }
          }
          return moves;
        });
  }

  // Sequentially reserves 64K section capacity and updates class owning files / `classes` sets for
  // valid moves in `plannedMoves`, then updates item reference counts concurrently.
  private List<ClassMove> commitAndApplyWave(
      List<ClassMove> plannedMoves, ExecutorService executorService) throws ExecutionException {
    if (plannedMoves.isEmpty()) {
      return new ArrayList<>();
    }
    for (FileRefinementState state : fileStates) {
      state.resetWaveBuffers();
    }

    List<ClassMove> committedMoves = new ArrayList<>(plannedMoves.size());
    for (ClassMove move : plannedMoves) {
      ClassRefinementState clazz = move.clazz;
      assert clazz.file == move.sourceState;
      assert move.sourceState != move.targetState;
      if (!move.targetState.addItemsIfCanFit(clazz.items)) {
        continue;
      }
      clazz.file = move.targetState;
      boolean removed = move.sourceState.file.indexedItems.classes.remove(clazz.getOwner());
      assert removed;
      boolean added = move.targetState.file.indexedItems.classes.add(clazz.getOwner());
      assert added;

      move.sourceState.waveRemoved.add(clazz.items);
      committedMoves.add(move);
    }

    if (committedMoves.isEmpty()) {
      return committedMoves;
    }

    applyWaveReferenceCounterUpdatesConcurrently(executorService);
    return committedMoves;
  }

  // Collects deduplicated adjacent (+/-2) and referenced program classes in deterministic order for
  // all classes moved in the current wave, pairing each with the moved class's destination file.
  private List<CascadeCandidate> collectWaveCascadeCandidates(List<ClassMove> movedClasses) {
    List<CascadeCandidate> candidates = new ArrayList<>();
    Set<ClassRefinementState> seen = new ReferenceOpenHashSet<>();
    int numClasses = classes.size();
    for (ClassMove movedClass : movedClasses) {
      ClassRefinementState clazz = movedClass.clazz;
      FileRefinementState sourceState = movedClass.sourceState;
      FileRefinementState targetState = movedClass.targetState;
      assert sourceState != targetState;
      // See `cascadeFromMovedClass` for why +/-2 neighbors capture related peers cheaply.
      int start = Math.max(0, clazz.index - 2);
      int end = Math.min(numClasses - 1, clazz.index + 2);
      for (int neighborIndex = start; neighborIndex <= end; neighborIndex++) {
        addCascadeCandidate(
            classes.get(neighborIndex), clazz, sourceState, targetState, seen, candidates);
      }
      // Also reconsider program classes referenced by `clazz` that remain in `sourceState`.
      for (DexType type : clazz.items.getTypesWithDeterministicOrder()) {
        addCascadeCandidate(
            typeToClass.get(type), clazz, sourceState, targetState, seen, candidates);
      }
    }
    return candidates;
  }

  private static void addCascadeCandidate(
      ClassRefinementState candidate,
      ClassRefinementState movedClass,
      FileRefinementState sourceState,
      FileRefinementState targetHint,
      Set<ClassRefinementState> seen,
      List<CascadeCandidate> candidates) {
    if (candidate != null
        && candidate != movedClass
        && candidate.file == sourceState
        && seen.add(candidate)) {
      candidates.add(new CascadeCandidate(candidate, targetHint));
    }
  }

  private List<ClassMove> evaluateCascadeConcurrently(
      List<CascadeCandidate> candidates, ExecutorService executorService)
      throws ExecutionException {
    return processListBucketsConcurrently(
        candidates,
        TARGET_FILE_BUCKET_SIZE,
        executorService,
        bucket -> {
          List<ClassMove> moves = new ArrayList<>();
          for (CascadeCandidate candidate : bucket) {
            ClassRefinementState clazz = candidate.clazz;
            FileRefinementState sourceState = clazz.file;
            FileRefinementState targetState = candidate.targetHint;
            assert targetState != sourceState;
            assert targetState.active;
            if (!targetState.cannotFit(clazz.items)) {
              int savings = countItemsWithReferenceCountOne(clazz.items, sourceState);
              if (savings >= 1
                  && countNewItemsBounded(clazz.items, targetState.file, savings - 1) < savings) {
                moves.add(new ClassMove(clazz, sourceState, targetState));
              }
            }
          }
          return moves;
        });
  }

  // Updates each touched (file, item-kind) Reference2IntOpenHashMap concurrently across the wave's
  // removed and added classes. Each task mutates a disjoint map.
  private void applyWaveReferenceCounterUpdatesConcurrently(ExecutorService executorService)
      throws ExecutionException {
    TaskCollection<Void> tasks =
        new TaskCollection<>(options, executorService, fileStates.size() * 7);
    for (FileRefinementState state : fileStates) {
      if (state.waveAdded.isEmpty() && state.waveRemoved.isEmpty()) {
        continue;
      }
      VirtualFileIndexedItemCollection fileItems = state.file.indexedItems;
      submitWaveUpdateTask(tasks, fileItems.callSites, state, e -> e.callSites);
      submitWaveUpdateTask(tasks, fileItems.fields, state, e -> e.fields);
      submitWaveUpdateTask(tasks, fileItems.methods, state, e -> e.methods);
      submitWaveUpdateTask(tasks, fileItems.methodHandles, state, e -> e.methodHandles);
      submitWaveUpdateTask(tasks, fileItems.protos, state, e -> e.protos);
      submitWaveUpdateTask(tasks, fileItems.strings, state, e -> e.strings);
      submitWaveUpdateTask(tasks, fileItems.types, state, e -> e.types);
    }
    tasks.await();
    assert verifyTargetFilesNotFull();
  }

  private boolean verifyTargetFilesNotFull() {
    for (FileRefinementState state : fileStates) {
      if (!state.waveAdded.isEmpty()) {
        assert state.file.indexedItems.fields.size() <= state.maxFields;
        assert state.file.indexedItems.methods.size() <= VirtualFile.MAX_ENTRIES;
        assert state.file.indexedItems.types.size() <= state.maxTypes;
      }
    }
    return true;
  }

  private <T> void submitWaveUpdateTask(
      TaskCollection<Void> tasks,
      Reference2IntOpenHashMap<T> map,
      FileRefinementState state,
      Function<ExpandedClassItems, T[]> itemsGetter)
      throws ExecutionException {
    tasks.submit(
        () -> {
          for (ExpandedClassItems items : state.waveRemoved) {
            decrementReferenceCounters(map, itemsGetter.apply(items));
          }
          for (ExpandedClassItems items : state.waveAdded) {
            incrementReferenceCounters(map, itemsGetter.apply(items));
          }
        });
  }

  // Immediately reconsiders nearby classes (+/-2 in DexType order) and program classes referenced
  // by `movedClass` that remain in `sourceState`. Dropping items from `movedClass` may leave
  // those peers as the sole remaining referrer (`refCount == 1`) so they can now move too.
  //
  // Because `classes` is sorted in DexType order and `getTypesWithDeterministicOrder()` only
  // follows
  // outgoing references, checking a small +/-2 neighbor window cheaply catches related peers
  // without outgoing edges — reverse-direction referrers (e.g., `Outer$1` before `Outer` or `Foo`
  // before `FooKt`) and non-mutually-referencing sibling classes (`R$*`, `Outer$A`/`Outer$B`,
  // co-named minifier peers) — without building a reverse-reference index.
  private void cascadeFromMovedClass(
      ClassRefinementState movedClass, FileRefinementState sourceState) {
    int start = Math.max(0, movedClass.index - 2);
    int end = Math.min(classes.size() - 1, movedClass.index + 2);
    for (int neighborIndex = start; neighborIndex <= end; neighborIndex++) {
      ClassRefinementState neighbor = classes.get(neighborIndex);
      if (neighbor != movedClass && neighbor.file == sourceState) {
        tryMoveSingleClass(neighbor);
      }
    }
    // Reconsider program classes referenced by `movedClass` that remain in `sourceState` in
    // deterministic DexType order.
    for (DexType type : movedClass.items.getTypesWithDeterministicOrder()) {
      ClassRefinementState referenced = typeToClass.get(type);
      if (referenced != null && referenced != movedClass && referenced.file == sourceState) {
        tryMoveSingleClass(referenced);
      }
    }
  }

  // Re-evaluates `clazz` against live reference counts and moves it if a strictly beneficial target
  // file still exists.
  private boolean tryMoveSingleClass(ClassRefinementState clazz) {
    FileRefinementState sourceState = clazz.file;
    int savings = countItemsWithReferenceCountOne(clazz.items, sourceState);
    FileRefinementState bestTarget = findBestTargetForClass(clazz.items, sourceState, savings);
    if (bestTarget != null) {
      executeMove(clazz, sourceState, bestTarget);
      return true;
    }
    return false;
  }

  // Moves `clazz` from `sourceState` to `targetState` and updates all item reference counts in both
  // files immediately so subsequent decisions observe the exact post-move state.
  private void executeMove(
      ClassRefinementState clazz,
      FileRefinementState sourceState,
      FileRefinementState targetState) {
    assert clazz.file == sourceState;
    clazz.file = targetState;
    ExpandedClassItems items = clazz.items;
    VirtualFileIndexedItemCollection sourceItems = sourceState.file.indexedItems;
    VirtualFileIndexedItemCollection targetItems = targetState.file.indexedItems;

    boolean removed = sourceItems.classes.remove(clazz.getOwner());
    assert removed;
    boolean added = targetItems.classes.add(clazz.getOwner());
    assert added;

    decrementReferenceCounters(sourceItems.callSites, items.callSites);
    decrementReferenceCounters(sourceItems.fields, items.fields);
    decrementReferenceCounters(sourceItems.methods, items.methods);
    decrementReferenceCounters(sourceItems.methodHandles, items.methodHandles);
    decrementReferenceCounters(sourceItems.protos, items.protos);
    decrementReferenceCounters(sourceItems.strings, items.strings);
    decrementReferenceCounters(sourceItems.types, items.types);

    incrementReferenceCounters(targetItems.callSites, items.callSites);
    incrementReferenceCounters(targetItems.fields, items.fields);
    incrementReferenceCounters(targetItems.methods, items.methods);
    incrementReferenceCounters(targetItems.methodHandles, items.methodHandles);
    incrementReferenceCounters(targetItems.protos, items.protos);
    incrementReferenceCounters(targetItems.strings, items.strings);
    incrementReferenceCounters(targetItems.types, items.types);
  }

  private boolean hasBeneficialTargetForClass(
      ExpandedClassItems items, FileRefinementState sourceState, int savings) {
    if (savings == 0) {
      return false;
    }
    for (FileRefinementState targetState : fileStates) {
      if (targetState != sourceState
          && targetState.active
          && !targetState.cannotFit(items)
          && countNewItemsBounded(items, targetState.file, savings - 1) < savings) {
        return true;
      }
    }
    return false;
  }

  // Finds the best active target file into which a class with `items` fits and where moving it
  // yields the largest strict net reduction in indexed items (new items added to target < items
  // uniquely referenced in source), breaking ties by lowest file index.
  private FileRefinementState findBestTargetForClass(
      ExpandedClassItems items, FileRefinementState sourceState, int savings) {
    if (savings == 0) {
      return null;
    }
    // TODO(b/473427453): To improve build speed, consider if we can return null here if the
    //  estimated savings are small compared to the number of items in the class (i.e., the class
    //  already fits well in the current dex file).
    FileRefinementState bestTarget = null;
    int bestCost = savings;
    for (FileRefinementState targetState : fileStates) {
      if (targetState == sourceState || !targetState.active || targetState.cannotFit(items)) {
        continue;
      }
      int cost = countNewItemsBounded(items, targetState.file, bestCost - 1);
      if (cost < bestCost) {
        bestCost = cost;
        bestTarget = targetState;
        if (bestCost == 0) {
          break;
        }
      }
    }
    return bestTarget;
  }

  private int countItemsWithReferenceCountOne(
      ExpandedClassItems items, FileRefinementState sourceState) {
    VirtualFileIndexedItemCollection fileItems = sourceState.file.indexedItems;
    int result = 0;
    if (!enableContainerDex) {
      // Container DEX files share a single string_ids table across all sections, so moving classes
      // between sections does not save or duplicate strings.
      result += internalCountItemsWithReferenceCountOne(fileItems.strings, items.strings);
    }
    result += internalCountItemsWithReferenceCountOne(fileItems.methods, items.methods);
    result += internalCountItemsWithReferenceCountOne(fileItems.fields, items.fields);
    result += internalCountItemsWithReferenceCountOne(fileItems.protos, items.protos);
    result += internalCountItemsWithReferenceCountOne(fileItems.types, items.types);
    result += internalCountItemsWithReferenceCountOne(fileItems.callSites, items.callSites);
    result += internalCountItemsWithReferenceCountOne(fileItems.methodHandles, items.methodHandles);
    return result;
  }

  private static <T> int internalCountItemsWithReferenceCountOne(
      Reference2IntMap<T> map, T[] array) {
    int count = 0;
    for (T item : array) {
      if (map.getInt(item) == 1) {
        count++;
      }
    }
    return count;
  }

  // Counts how many items in `items` are currently absent from `targetFile`, stopping early as soon
  // as the count exceeds `maxAllowedCost`.
  private int countNewItemsBounded(
      ExpandedClassItems items, VirtualFile targetFile, int maxAllowedCost) {
    VirtualFileIndexedItemCollection fileItems = targetFile.indexedItems;
    int cost = 0;
    if (!enableContainerDex) {
      cost = countMissingBounded(fileItems.strings, items.strings, cost, maxAllowedCost);
      if (cost > maxAllowedCost) {
        return cost;
      }
    }
    cost = countMissingBounded(fileItems.methods, items.methods, cost, maxAllowedCost);
    if (cost > maxAllowedCost) {
      return cost;
    }
    cost = countMissingBounded(fileItems.fields, items.fields, cost, maxAllowedCost);
    if (cost > maxAllowedCost) {
      return cost;
    }
    cost = countMissingBounded(fileItems.protos, items.protos, cost, maxAllowedCost);
    if (cost > maxAllowedCost) {
      return cost;
    }
    cost = countMissingBounded(fileItems.types, items.types, cost, maxAllowedCost);
    if (cost > maxAllowedCost) {
      return cost;
    }
    cost = countMissingBounded(fileItems.callSites, items.callSites, cost, maxAllowedCost);
    if (cost > maxAllowedCost) {
      return cost;
    }
    return countMissingBounded(fileItems.methodHandles, items.methodHandles, cost, maxAllowedCost);
  }

  private static <T> int countMissingBounded(
      Reference2IntMap<T> map, T[] array, int currentCost, int maxAllowedCost) {
    for (T item : array) {
      if (map.getInt(item) == 0 && ++currentCost > maxAllowedCost) {
        return currentCost;
      }
    }
    return currentCost;
  }

  // Mutable refinement state for a single class in the partition, bundling its deterministic index,
  // pre-expanded DEX references, and current owning file.
  private static final class ClassRefinementState {

    final int index;
    final ExpandedClassItems items;
    FileRefinementState file;

    ClassRefinementState(int index, ExpandedClassItems items, FileRefinementState file) {
      this.index = index;
      this.items = items;
      this.file = file;
    }

    DexProgramClass getOwner() {
      return items.owner;
    }

    DexType getType() {
      return items.owner.getType();
    }
  }

  // Records a Phase 1 candidate class together with its initial owning file and exclusive savings.
  private static final class ClassMoveCandidate {

    final ClassRefinementState clazz;
    final FileRefinementState initialFile;
    final int savings;

    ClassMoveCandidate(ClassRefinementState clazz, FileRefinementState initialFile, int savings) {
      this.clazz = clazz;
      this.initialFile = initialFile;
      this.savings = savings;
    }
  }

  // Records a planned or committed move of a class from `sourceState` to `targetState`.
  private static final class ClassMove {

    final ClassRefinementState clazz;
    final FileRefinementState sourceState;
    final FileRefinementState targetState;

    ClassMove(
        ClassRefinementState clazz,
        FileRefinementState sourceState,
        FileRefinementState targetState) {
      this.clazz = clazz;
      this.sourceState = sourceState;
      this.targetState = targetState;
    }
  }

  // Records a class queued for cascade re-evaluation paired with its triggering peer's destination
  // file.
  private static final class CascadeCandidate {

    final ClassRefinementState clazz;
    final FileRefinementState targetHint;

    CascadeCandidate(ClassRefinementState clazz, FileRefinementState targetHint) {
      this.clazz = clazz;
      this.targetHint = targetHint;
    }
  }

  // Tracks per-wave capacity for one DEX section (fields, methods, or types) of a target file.
  // Uses an O(1) array-length upper bound while headroom is ample and lazily switches to exact
  // deduplicated new-item tracking when approaching the 64K limit.
  private static final class WaveSectionBudget<T> {
    private int reserved;
    private boolean exact;
    private ReferenceOpenHashSet<T> waveNew;

    void reset() {
      reserved = 0;
      exact = false;
      if (waveNew != null) {
        waveNew.clear();
      }
    }

    boolean canFit(
        T[] array,
        Reference2IntMap<T> targetFileReferenceCounters,
        int freeLimit,
        List<ExpandedClassItems> waveAdded,
        Function<ExpandedClassItems, T[]> itemsGetter) {
      // Fast path before hitting capacity pressure: check whether adding all items in `array` on
      // top of previously reserved counts fits within `freeLimit`, without accounting for
      // deduplication against the target file or earlier moves in this wave.
      if (!exact && reserved + array.length <= freeLimit) {
        return true;
      }
      // Once the conservative bound reaches `freeLimit`, materialize `waveNew` with all items
      // missing from `targetFileReferenceCounters` across classes already accepted in this wave.
      if (!exact) {
        exact = true;
        if (waveNew == null) {
          waveNew = new ReferenceOpenHashSet<>();
        }
        for (ExpandedClassItems added : waveAdded) {
          addMissingToWaveNew(itemsGetter.apply(added), targetFileReferenceCounters);
        }
      }
      int missing = waveNew.size();
      if (missing > freeLimit) {
        return false;
      }
      // Count items in `array` absent from both the pre-wave target file and `waveNew`, exiting
      // early as soon as adding them would exceed `freeLimit`.
      for (T item : array) {
        if (targetFileReferenceCounters.getInt(item) == 0
            && !waveNew.contains(item)
            && ++missing > freeLimit) {
          return false;
        }
      }
      return true;
    }

    void reserve(T[] array, Reference2IntMap<T> targetFileReferenceCounters) {
      if (exact) {
        addMissingToWaveNew(array, targetFileReferenceCounters);
        reserved = waveNew.size();
      } else {
        reserved += array.length;
      }
    }

    private void addMissingToWaveNew(T[] array, Reference2IntMap<T> targetFileReferenceCounters) {
      for (T item : array) {
        if (targetFileReferenceCounters.getInt(item) == 0) {
          waveNew.add(item);
        }
      }
    }
  }

  // Mutable refinement state for one VirtualFile, tracking cached 64K section limits, whether
  // the file remains non-empty (active), and per-wave pending moves and exact capacity checks.
  private static final class FileRefinementState {

    final VirtualFile file;
    final int maxFields;
    final int maxTypes;
    boolean active = true;

    final List<ExpandedClassItems> waveAdded = new ArrayList<>();
    final List<ExpandedClassItems> waveRemoved = new ArrayList<>();
    final WaveSectionBudget<DexField> waveFieldBudget = new WaveSectionBudget<>();
    final WaveSectionBudget<DexMethod> waveMethodBudget = new WaveSectionBudget<>();
    final WaveSectionBudget<DexType> waveTypeBudget = new WaveSectionBudget<>();

    FileRefinementState(VirtualFile file) {
      this.file = file;
      this.maxFields = file.getMaxNumberOfFields();
      this.maxTypes = file.getMaxNumberOfTypes();
    }

    boolean isEmpty() {
      return file.isEmpty();
    }

    void resetWaveBuffers() {
      waveAdded.clear();
      waveRemoved.clear();
      waveFieldBudget.reset();
      waveMethodBudget.reset();
      waveTypeBudget.reset();
    }

    boolean addItemsIfCanFit(ExpandedClassItems items) {
      VirtualFileIndexedItemCollection targetItems = file.indexedItems;
      int freeFields = maxFields - targetItems.fields.size();
      int freeMethods = VirtualFile.MAX_ENTRIES - targetItems.methods.size();
      int freeTypes = maxTypes - targetItems.types.size();
      if (!waveFieldBudget.canFit(
              items.fields, targetItems.fields, freeFields, waveAdded, e -> e.fields)
          || !waveMethodBudget.canFit(
              items.methods, targetItems.methods, freeMethods, waveAdded, e -> e.methods)
          || !waveTypeBudget.canFit(
              items.types, targetItems.types, freeTypes, waveAdded, e -> e.types)) {
        return false;
      }
      waveFieldBudget.reserve(items.fields, targetItems.fields);
      waveMethodBudget.reserve(items.methods, targetItems.methods);
      waveTypeBudget.reserve(items.types, targetItems.types);
      waveAdded.add(items);
      return true;
    }

    // Checks directly whether adding the items missing from `file.indexedItems` would exceed this
    // file's DEX field, method, or type limits.
    boolean cannotFit(ExpandedClassItems items) {
      assert file.getTransaction().isEmpty();
      VirtualFileIndexedItemCollection targetItems = file.indexedItems;
      return exceedsMissingLimit(
              items.fields, targetItems.fields, maxFields - targetItems.fields.size())
          || exceedsMissingLimit(
              items.methods,
              targetItems.methods,
              VirtualFile.MAX_ENTRIES - targetItems.methods.size())
          || exceedsMissingLimit(
              items.types, targetItems.types, maxTypes - targetItems.types.size());
    }

    // Returns true if adding items in `array` not yet in `map` exceeds `missingLimit`.
    private static <T> boolean exceedsMissingLimit(
        T[] array, Reference2IntMap<T> map, int missingLimit) {
      if (missingLimit < 0) {
        return true;
      }
      if (array.length <= missingLimit) {
        return false;
      }
      int missing = 0;
      for (T item : array) {
        if (map.getInt(item) == 0 && ++missing > missingLimit) {
          return true;
        }
      }
      return false;
    }
  }
}
