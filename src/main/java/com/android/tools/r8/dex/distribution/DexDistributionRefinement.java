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
import com.android.tools.r8.utils.internal.ArrayUtils;
import com.android.tools.r8.utils.internal.ListUtils;
import com.android.tools.r8.utils.timing.Timing;
import com.google.common.base.Predicate;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntArrays;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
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

  @FunctionalInterface
  private interface IntRangeConsumer {
    void accept(int start, int end);
  }

  private final AppView<?> appView;
  private final InternalOptions options;
  private final VirtualFileCycler cycler;
  private final boolean enableContainerDex;

  // Per-file state across refinement passes for each VirtualFile in the partition: cached 64K
  // section limits and whether the file remains non-empty (active).
  private final FileRefinementState[] fileStates;
  // Flat array of expanded items across all files in deterministic (file, DexType) order.
  private ExpandedClassItems[] allClassItems;
  // Current owning FileRefinementState for each class in allClassItems.
  private FileRefinementState[] classFile;
  // Maps each program DexType in the partition to its index in allClassItems (-1 if absent).
  private Reference2IntOpenHashMap<DexType> typeToClassIndex;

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
    this.fileStates =
        ArrayUtils.initialize(
            new FileRefinementState[filesSubjectToRefinement.size()],
            i -> new FileRefinementState(filesSubjectToRefinement.get(i)));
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

    int numClasses = 0;
    for (FileRefinementState state : fileStates) {
      numClasses += state.file.classes().size();
    }

    // Sort classes in each virtual file by DexType for deterministic candidate evaluation and
    // moves, and populate the flat global arrays directly.
    allClassItems = new ExpandedClassItems[numClasses];
    classFile = new FileRefinementState[numClasses];
    typeToClassIndex = new Reference2IntOpenHashMap<>(numClasses);
    typeToClassIndex.defaultReturnValue(-1);
    DexProgramClass[] allClasses = new DexProgramClass[numClasses];
    int[] fileOffsets = new int[fileStates.length + 1];
    int offset = 0;
    for (int i = 0; i < fileStates.length; i++) {
      FileRefinementState state = fileStates[i];
      DexProgramClass[] sorted = state.file.classes().toArray(DexProgramClass.EMPTY_ARRAY);
      Arrays.sort(sorted, Comparator.comparing(DexClass::getType));
      System.arraycopy(sorted, 0, allClasses, offset, sorted.length);
      Arrays.fill(classFile, offset, offset + sorted.length, state);
      for (int j = 0; j < sorted.length; j++) {
        typeToClassIndex.put(sorted[j].getType(), offset + j);
      }
      offset += sorted.length;
      fileOffsets[i + 1] = offset;
    }

    // Expand each class's transitive DEX references into compact ExpandedClassItems.
    expandItemsConcurrently(allClasses, executorService);

    // Concurrently compute initial reference counters for each virtual file. Each (file, item-kind)
    // pair owns a separate Reference2IntOpenHashMap, so all tasks update disjoint maps without
    // synchronization.
    computeReferenceCountersConcurrently(fileOffsets, executorService);

    timing.end();
  }

  private void expandItemsConcurrently(
      DexProgramClass[] allClasses, ExecutorService executorService) throws ExecutionException {
    LensCodeRewriterUtils rewriter = new LensCodeRewriterUtils(appView, true);
    processIndexBuckets(
        0,
        allClasses.length,
        EXPAND_BUCKET_SIZE,
        executorService,
        (bucketStart, bucketEnd) -> {
          ExpandedItemCollector collector = new ExpandedItemCollector(appView);
          for (int classId = bucketStart; classId < bucketEnd; classId++) {
            allClassItems[classId] = collector.expand(allClasses[classId], rewriter);
          }
        });
  }

  private void computeReferenceCountersConcurrently(
      int[] fileOffsets, ExecutorService executorService) throws ExecutionException {
    TaskCollection<Void> taskCollection =
        new TaskCollection<>(options, executorService, fileStates.length * 7);
    for (int i = 0; i < fileStates.length; i++) {
      int start = fileOffsets[i];
      int end = fileOffsets[i + 1];
      VirtualFileIndexedItemCollection items = fileStates[i].file.indexedItems;
      submitCountReferencesTask(taskCollection, items.callSites, start, end, e -> e.callSites);
      submitCountReferencesTask(taskCollection, items.fields, start, end, e -> e.fields);
      submitCountReferencesTask(taskCollection, items.methods, start, end, e -> e.methods);
      submitCountReferencesTask(
          taskCollection, items.methodHandles, start, end, e -> e.methodHandles);
      submitCountReferencesTask(taskCollection, items.protos, start, end, e -> e.protos);
      submitCountReferencesTask(taskCollection, items.strings, start, end, e -> e.strings);
      submitCountReferencesTask(taskCollection, items.types, start, end, e -> e.types);
    }
    taskCollection.await();
  }

  private <T> void submitCountReferencesTask(
      TaskCollection<Void> tasks,
      Reference2IntOpenHashMap<T> map,
      int start,
      int end,
      Function<ExpandedClassItems, T[]> itemsGetter)
      throws ExecutionException {
    tasks.submit(
        () -> {
          for (int classId = start; classId < end; classId++) {
            incrementReferenceCounters(map, itemsGetter.apply(allClassItems[classId]));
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
    if (ArrayUtils.any(fileStates, FileRefinementState::isEmpty)) {
      cycler.removeEmptyFilesAndRenumber();
    }
  }

  // Runs up to `passes` global refinement passes. Each pass screens all active classes in parallel
  // against the initial pass snapshot, sorts candidates by descending savings, and applies moves
  // with live reference-count updates and immediate neighbor/type cascade.
  private void runPasses(int passes, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    PassScratch scratch = new PassScratch(allClassItems.length);
    for (int pass = 0; pass < passes; pass++) {
      boolean changed;
      try (Timing t = timing.begin(pass, p -> "Pass " + p)) {
        changed = runPass(scratch, executorService, timing);
      }
      if (!changed) {
        break;
      }
    }
  }

  private boolean runPass(PassScratch scratch, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    int numClasses = allClassItems.length;

    // Phase 1: Concurrently screen active classes for those with at least one beneficial target
    // file against the initial pass snapshot.
    try (Timing t1 = timing.begin("Compute target files")) {
      processIndexBuckets(
          0,
          numClasses,
          TARGET_FILE_BUCKET_SIZE,
          executorService,
          (bucketStart, bucketEnd) -> {
            Timing threadTiming = timing.createThreadTiming("Compute target files", options);
            for (int classId = bucketStart; classId < bucketEnd; classId++) {
              FileRefinementState sourceState = classFile[classId];
              ExpandedClassItems items = allClassItems[classId];
              int savings = countItemsWithReferenceCountOne(items, sourceState);
              if (hasBeneficialTargetForClass(items, sourceState, savings)) {
                scratch.classSavings[classId] = savings;
                scratch.candidateSources[classId] = sourceState;
              } else {
                scratch.classSavings[classId] = -1;
              }
            }
            threadTiming.end().notifyThreadTimingFinished();
          });
    }

    // Phase 2: Order candidates by descending exclusive savings and apply moves with live
    // reference-count updates and immediate neighbor/type cascade.
    boolean changed;
    try (Timing t2 = timing.begin("Move classes to target files")) {
      int numCandidates = 0;
      for (int classId = 0; classId < numClasses; classId++) {
        if (scratch.classSavings[classId] != -1) {
          scratch.classMoveOrder[numCandidates++] = classId;
        }
      }
      sortDescendingByScore(scratch.classMoveOrder, numCandidates, scratch.classSavings);
      if (numCandidates <= SEQUENTIAL_CANDIDATE_THRESHOLD || fileStates.length == 2) {
        changed = applyMovesSequentially(scratch.classMoveOrder, numCandidates);
      } else {
        scratch.ensureWaveBuffers(numClasses);
        changed = applyMovesInWaves(numCandidates, scratch, executorService);
      }
    }

    for (FileRefinementState state : fileStates) {
      if (state.active && state.isEmpty()) {
        state.active = false;
      }
    }
    return changed;
  }

  private void processIndexBuckets(
      int start,
      int end,
      int bucketSize,
      ExecutorService executorService,
      IntRangeConsumer consumer)
      throws ExecutionException {
    if (start >= end) {
      return;
    }
    int total = end - start;
    if (total <= bucketSize || options.getThreadingModule().isSingleThreaded()) {
      consumer.accept(start, end);
      return;
    }
    int numBuckets = (total + bucketSize - 1) / bucketSize;
    TaskCollection<Void> tasks = new TaskCollection<>(options, executorService, numBuckets);
    for (int bucketStart = start; bucketStart < end; bucketStart += bucketSize) {
      int from = bucketStart;
      int to = Math.min(end, bucketStart + bucketSize);
      tasks.submit(() -> consumer.accept(from, to));
    }
    tasks.await();
  }

  private boolean applyMovesSequentially(int[] classMoveOrder, int numCandidates) {
    boolean changed = false;
    for (int idx = 0; idx < numCandidates; idx++) {
      int classId = classMoveOrder[idx];
      FileRefinementState sourceState = classFile[classId];
      if (tryMoveSingleClass(classId)) {
        changed = true;
        cascadeFromMovedClass(classId, sourceState);
      }
    }
    return changed;
  }

  // Processes large candidate sets in bounded waves so target evaluation, cascade evaluation, and
  // reference-counter map updates run concurrently while preserving 64K section limits.
  private boolean applyMovesInWaves(
      int numCandidates, PassScratch scratch, ExecutorService executorService)
      throws ExecutionException {
    boolean changed = false;
    for (int waveStart = 0; waveStart < numCandidates; waveStart += WAVE_SIZE) {
      int waveEnd = Math.min(numCandidates, waveStart + WAVE_SIZE);
      evaluateWaveConcurrently(waveStart, waveEnd, scratch, executorService);

      if (commitAndApplyWave(
          scratch.classMoveOrder, waveStart, waveEnd, scratch, executorService)) {
        changed = true;
        collectWaveCascadeCandidates(scratch.nextWaveId++, scratch);
        if (!scratch.cascadeCandidates.isEmpty()) {
          evaluateCascadeConcurrently(scratch, executorService);
          commitAndApplyWave(
              scratch.cascadeCandidates.elements(),
              0,
              scratch.cascadeCandidates.size(),
              scratch,
              executorService);
        }
      }
    }
    return changed;
  }

  private void evaluateWaveConcurrently(
      int waveStart, int waveEnd, PassScratch scratch, ExecutorService executorService)
      throws ExecutionException {
    processIndexBuckets(
        waveStart,
        waveEnd,
        TARGET_FILE_BUCKET_SIZE,
        executorService,
        (bucketStart, bucketEnd) -> {
          for (int idx = bucketStart; idx < bucketEnd; idx++) {
            int classId = scratch.classMoveOrder[idx];
            FileRefinementState sourceState = classFile[classId];
            // Skip classes that an earlier wave's cascade step already moved out of their Phase 1
            // source file in this pass.
            if (sourceState != scratch.candidateSources[classId]) {
              scratch.waveTargets[classId] = null;
              continue;
            }
            ExpandedClassItems items = allClassItems[classId];
            int savings = countItemsWithReferenceCountOne(items, sourceState);
            // Evaluate the best target against live reference counts and file capacities (Phase 1
            // only screened against the initial pass snapshot without retaining target files).
            scratch.waveTargets[classId] =
                savings >= 1 ? findBestTargetForClass(items, sourceState, savings) : null;
          }
        });
  }

  // Sequentially reserves 64K section capacity and updates `classFile` / `classes` sets for valid
  // moves in `ids[start..end)`, then updates item reference counts concurrently.
  private boolean commitAndApplyWave(
      int[] ids, int start, int end, PassScratch scratch, ExecutorService executorService)
      throws ExecutionException {
    scratch.movedClasses.clear();
    for (FileRefinementState state : fileStates) {
      state.resetWaveBuffers();
    }

    for (int idx = start; idx < end; idx++) {
      int classId = ids[idx];
      FileRefinementState targetState = scratch.waveTargets[classId];
      if (targetState == null) {
        continue;
      }
      FileRefinementState sourceState = classFile[classId];
      assert sourceState != targetState;
      ExpandedClassItems items = allClassItems[classId];
      if (!targetState.addItemsIfCanFit(items)) {
        continue;
      }
      classFile[classId] = targetState;
      boolean removed = sourceState.file.indexedItems.classes.remove(items.owner);
      assert removed;
      boolean added = targetState.file.indexedItems.classes.add(items.owner);
      assert added;

      sourceState.waveRemoved.add(items);
      scratch.movedClasses.add(new MovedClass(classId, sourceState, targetState));
    }

    if (scratch.movedClasses.isEmpty()) {
      return false;
    }

    applyWaveReferenceCounterUpdatesConcurrently(executorService);
    return true;
  }

  // Collects deduplicated adjacent (+/-2) and referenced program classes in deterministic order for
  // all classes moved in the current wave, pairing each with the moved class's destination file.
  private void collectWaveCascadeCandidates(int waveId, PassScratch scratch) {
    scratch.cascadeCandidates.clear();
    scratch.cascadeTargetHints.clear();
    int numClasses = allClassItems.length;
    for (MovedClass movedClass : scratch.movedClasses) {
      int movedClassId = movedClass.classId;
      FileRefinementState sourceState = movedClass.sourceState;
      FileRefinementState targetState = movedClass.targetState;
      assert sourceState != targetState;
      // See `cascadeFromMovedClass` for why +/-2 neighbors capture related peers cheaply.
      int start = Math.max(0, movedClassId - 2);
      int end = Math.min(numClasses - 1, movedClassId + 2);
      for (int neighbor = start; neighbor <= end; neighbor++) {
        if (neighbor != movedClassId
            && classFile[neighbor] == sourceState
            && scratch.lastSeenWaveId[neighbor] != waveId) {
          scratch.lastSeenWaveId[neighbor] = waveId;
          scratch.cascadeCandidates.add(neighbor);
          scratch.cascadeTargetHints.add(targetState);
        }
      }
      // Also reconsider program classes referenced by `movedClassId` that remain in `sourceState`.
      for (DexType type : allClassItems[movedClassId].getTypesWithDeterministicOrder()) {
        int referencedClassId = typeToClassIndex.getInt(type);
        if (referencedClassId >= 0
            && referencedClassId != movedClassId
            && classFile[referencedClassId] == sourceState
            && scratch.lastSeenWaveId[referencedClassId] != waveId) {
          scratch.lastSeenWaveId[referencedClassId] = waveId;
          scratch.cascadeCandidates.add(referencedClassId);
          scratch.cascadeTargetHints.add(targetState);
        }
      }
    }
  }

  private void evaluateCascadeConcurrently(PassScratch scratch, ExecutorService executorService)
      throws ExecutionException {
    processIndexBuckets(
        0,
        scratch.cascadeCandidates.size(),
        TARGET_FILE_BUCKET_SIZE,
        executorService,
        (bucketStart, bucketEnd) -> {
          int[] cascadeIds = scratch.cascadeCandidates.elements();
          for (int idx = bucketStart; idx < bucketEnd; idx++) {
            int classId = cascadeIds[idx];
            FileRefinementState sourceState = classFile[classId];
            FileRefinementState targetState = scratch.cascadeTargetHints.get(idx);
            assert targetState != sourceState;
            assert targetState.active;
            ExpandedClassItems items = allClassItems[classId];
            if (targetState.cannotFit(items)) {
              scratch.waveTargets[classId] = null;
            } else {
              int savings = countItemsWithReferenceCountOne(items, sourceState);
              scratch.waveTargets[classId] =
                  savings >= 1
                          && countNewItemsBounded(items, targetState.file, savings - 1) < savings
                      ? targetState
                      : null;
            }
          }
        });
  }

  // Updates each touched (file, item-kind) Reference2IntOpenHashMap concurrently across the wave's
  // removed and added classes. Each task mutates a disjoint map.
  private void applyWaveReferenceCounterUpdatesConcurrently(ExecutorService executorService)
      throws ExecutionException {
    TaskCollection<Void> tasks =
        new TaskCollection<>(options, executorService, fileStates.length * 7);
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

  // Sorts `order[0..count)` in descending order of `scores[id]`. Because mergeSort is stable, ties
  // preserve the input order (typically ascending class index) for determinism.
  private static void sortDescendingByScore(int[] order, int count, int[] scores) {
    IntArrays.mergeSort(order, 0, count, (a, b) -> Integer.compare(scores[b], scores[a]));
  }

  // Immediately reconsiders nearby classes (+/-2 in DexType order) and program classes referenced
  // by `movedClassId` that remain in `sourceState`. Dropping items from `movedClassId` may leave
  // those peers as the sole remaining referrer (`refCount == 1`) so they can now move too.
  //
  // Because `allClassItems` is sorted in DexType order and `getTypesWithDeterministicOrder()` only
  // follows outgoing references, checking a small +/-2 neighbor window cheaply catches related
  // peers without outgoing edges — reverse-direction referrers (e.g., `Outer$1` before `Outer` or
  // `Foo` before `FooKt`) and non-mutually-referencing sibling classes (`R$*`, `Outer$A`/`Outer$B`,
  // co-named minifier peers) — without building a reverse-reference index.
  private void cascadeFromMovedClass(int movedClassId, FileRefinementState sourceState) {
    int start = Math.max(0, movedClassId - 2);
    int end = Math.min(allClassItems.length - 1, movedClassId + 2);
    for (int neighbor = start; neighbor <= end; neighbor++) {
      if (neighbor != movedClassId && classFile[neighbor] == sourceState) {
        tryMoveSingleClass(neighbor);
      }
    }
    // Reconsider program classes referenced by `movedClassId` that remain in `sourceState` in
    // deterministic DexType order.
    for (DexType type : allClassItems[movedClassId].getTypesWithDeterministicOrder()) {
      int referencedClassId = typeToClassIndex.getInt(type);
      if (referencedClassId >= 0
          && referencedClassId != movedClassId
          && classFile[referencedClassId] == sourceState) {
        tryMoveSingleClass(referencedClassId);
      }
    }
  }

  // Re-evaluates class `classId` against live reference counts and moves it if a strictly
  // beneficial target file still exists.
  private boolean tryMoveSingleClass(int classId) {
    FileRefinementState sourceState = classFile[classId];
    ExpandedClassItems items = allClassItems[classId];
    int savings = countItemsWithReferenceCountOne(items, sourceState);
    FileRefinementState bestTarget = findBestTargetForClass(items, sourceState, savings);
    if (bestTarget != null) {
      executeMove(classId, sourceState, bestTarget);
      return true;
    }
    return false;
  }

  // Moves class `classId` from `sourceState` to `targetState` and updates all item reference counts
  // in both files immediately so subsequent decisions observe the exact post-move state.
  private void executeMove(
      int classId, FileRefinementState sourceState, FileRefinementState targetState) {
    assert classFile[classId] == sourceState;
    classFile[classId] = targetState;
    ExpandedClassItems items = allClassItems[classId];
    VirtualFileIndexedItemCollection sourceItems = sourceState.file.indexedItems;
    VirtualFileIndexedItemCollection targetItems = targetState.file.indexedItems;

    boolean removed = sourceItems.classes.remove(items.owner);
    assert removed;
    boolean added = targetItems.classes.add(items.owner);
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

  // Records a single move applied during a wave to seed immediate cascade candidates.
  private static final class MovedClass {

    final int classId;
    final FileRefinementState sourceState;
    final FileRefinementState targetState;

    MovedClass(int classId, FileRefinementState sourceState, FileRefinementState targetState) {
      this.classId = classId;
      this.sourceState = sourceState;
      this.targetState = targetState;
    }
  }

  // Reusable per-pass scratch buffers, with wave/cascade buffers allocated lazily when needed.
  private static final class PassScratch {

    // Exclusive item savings in the source file for each class ID (-1 if not a candidate this
    // pass).
    final int[] classSavings;
    // Phase 1 source file for each candidate class ID, used in wave mode to skip classes already
    // moved by an earlier wave's cascade step within the same pass.
    final FileRefinementState[] candidateSources;
    // Candidate class IDs for the current pass, sorted by descending `classSavings`.
    final int[] classMoveOrder;

    // Target file selected for each class ID in the current wave (null if not moving); lazily
    // allocated on the first wave-mode pass. Every class evaluated in a wave overwrites its own
    // `classId` slot, so stale entries from earlier waves or passes are never read.
    FileRefinementState[] waveTargets;
    // Last wave ID in which each class ID was queued for cascade (0 if never queued), avoiding
    // resetting the array across waves and passes.
    int[] lastSeenWaveId;
    // Monotonically increasing wave identifier shared across waves and passes (0 means unseen).
    int nextWaveId = 1;
    // Classes moved in the current wave commit step, used to seed cascade candidates.
    List<MovedClass> movedClasses;
    // Deduplicated class IDs queued for cascade evaluation after the current wave.
    IntArrayList cascadeCandidates;
    // Destination file of the triggering moved class for each entry in `cascadeCandidates`.
    List<FileRefinementState> cascadeTargetHints;

    PassScratch(int numClasses) {
      this.classSavings = new int[numClasses];
      this.candidateSources = new FileRefinementState[numClasses];
      this.classMoveOrder = new int[numClasses];
    }

    void ensureWaveBuffers(int numClasses) {
      if (waveTargets != null) {
        return;
      }
      this.waveTargets = new FileRefinementState[numClasses];
      this.lastSeenWaveId = new int[numClasses];
      this.movedClasses = new ArrayList<>();
      this.cascadeCandidates = new IntArrayList();
      this.cascadeTargetHints = new ArrayList<>();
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
