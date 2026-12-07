// Copyright (c) 2021, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.optimize.argumentpropagation;

import static com.android.tools.r8.ir.optimize.info.OptimizationFeedback.getSimpleFeedback;
import static com.android.tools.r8.optimize.argumentpropagation.unusedarguments.UnusedArgumentsAnalysis.computeUnusedArguments;
import static com.android.tools.r8.utils.internal.MapUtils.ignoreKey;
import static com.google.common.base.Predicates.alwaysTrue;

import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexEncodedMethod;
import com.android.tools.r8.graph.DexMethodSignature;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.DirectMappedDexApplication;
import com.android.tools.r8.graph.ImmediateProgramSubtypingInfo;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.graph.PrunedItems;
import com.android.tools.r8.graph.lens.GraphLens;
import com.android.tools.r8.ir.analysis.path.PathConstraintSupplier;
import com.android.tools.r8.ir.code.AbstractValueSupplier;
import com.android.tools.r8.ir.code.IRCode;
import com.android.tools.r8.ir.conversion.IRConverter;
import com.android.tools.r8.ir.conversion.LirConverter;
import com.android.tools.r8.ir.conversion.MethodConversionOptions;
import com.android.tools.r8.ir.conversion.MethodProcessor;
import com.android.tools.r8.ir.conversion.PostMethodProcessor;
import com.android.tools.r8.ir.conversion.PrimaryMethodProcessor;
import com.android.tools.r8.ir.conversion.PrimaryR8IRConverter;
import com.android.tools.r8.ir.optimize.info.OptimizationFeedbackDelayed;
import com.android.tools.r8.ir.optimize.info.OptimizationInfoRemover;
import com.android.tools.r8.ir.optimize.outliner.ReprocessingOptimization;
import com.android.tools.r8.optimize.argumentpropagation.codescanner.FieldStateCollection;
import com.android.tools.r8.optimize.argumentpropagation.codescanner.InFlowComparator;
import com.android.tools.r8.optimize.argumentpropagation.codescanner.MethodState;
import com.android.tools.r8.optimize.argumentpropagation.codescanner.MethodStateCollectionByReference;
import com.android.tools.r8.optimize.argumentpropagation.codescanner.VirtualRootMethodsAnalysis;
import com.android.tools.r8.optimize.argumentpropagation.codescanner.VirtualRootMethodsAnalysis.VirtualRootMethodsResult;
import com.android.tools.r8.optimize.argumentpropagation.reprocessingcriteria.ArgumentPropagatorReprocessingCriteriaCollection;
import com.android.tools.r8.optimize.argumentpropagation.unusedarguments.EffectivelyUnusedArgumentsAnalysis;
import com.android.tools.r8.optimize.argumentpropagation.utils.ProgramClassesBidirectedGraph;
import com.android.tools.r8.shaking.AppInfoWithLiveness;
import com.android.tools.r8.utils.ThreadUtils;
import com.android.tools.r8.utils.collections.DexMethodSignatureSet;
import com.android.tools.r8.utils.collections.ProgramMethodSet;
import com.android.tools.r8.utils.timing.Timing;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;

/** Optimization that propagates information about arguments from call sites to method entries. */
public class ArgumentPropagator implements ReprocessingOptimization {

  private enum Mode {
    INITIAL,
    FINAL;

    boolean isInitial() {
      return this == INITIAL;
    }

    boolean isFinal() {
      return this == FINAL;
    }
  }

  private final AppView<AppInfoWithLiveness> appView;
  private final Mode mode;

  private Set<DexProgramClass> classesWithSingleCallerInlinedInstanceInitializers;

  /**
   * Collects information about arguments from call sites, meanwhile pruning redundant information.
   *
   * <p>The data held by this instance is incomplete and should not be used for optimization until
   * processed by {@link ArgumentPropagatorOptimizationInfoPopulator}.
   */
  private ArgumentPropagatorCodeScanner codeScanner;

  /** Collects and solves constraints for effectively unused argument removal. */
  private EffectivelyUnusedArgumentsAnalysis effectivelyUnusedArgumentsAnalysis;

  /**
   * Analyzes the uses of arguments in methods to determine when reprocessing of methods will likely
   * not lead to any additional code optimizations.
   */
  private ArgumentPropagatorReprocessingCriteriaCollection reprocessingCriteriaCollection;

  private ArgumentPropagator(AppView<AppInfoWithLiveness> appView, Mode mode) {
    assert appView.enableWholeProgramOptimizations();
    assert appView.options().isOptimizing();
    assert appView.options().callSiteOptimizationOptions().isEnabled();
    this.appView = appView;
    this.mode = mode;
  }

  public static ArgumentPropagator create(AppView<AppInfoWithLiveness> appView) {
    return create(appView, Mode.INITIAL);
  }

  private static ArgumentPropagator create(AppView<AppInfoWithLiveness> appView, Mode mode) {
    if (!appView.enableWholeProgramOptimizations()
        || !appView.options().callSiteOptimizationOptions().isEnabled()) {
      return null;
    }
    return new ArgumentPropagator(appView, mode);
  }

  public static void runIfNecessary(
      AppView<AppInfoWithLiveness> appView, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    if (appView.hasCfByteCodePassThroughMethods()) {
      return;
    }
    ArgumentPropagator argumentPropagator = create(appView, Mode.FINAL);
    if (argumentPropagator != null) {
      argumentPropagator.run(executorService, timing);
    }
  }

  private void run(ExecutorService executorService, Timing timing) throws ExecutionException {
    try (Timing t0 = timing.begin("Argument propagator")) {
      initializeCodeScanner(executorService, timing);
      timing.begin("Scan");
      ThreadUtils.processItemsThatMatches(
          appView.appInfo().classes(),
          alwaysTrue(),
          (clazz, threadTiming) ->
              clazz.forEachProgramMethodMatching(
                  DexEncodedMethod::hasCode,
                  method -> {
                    IRCode code = method.buildIR(appView, MethodConversionOptions.nonConverting());
                    computeUnusedArguments(method, code, getSimpleFeedback(), threadTiming);
                    scan(method, code, null, threadTiming);
                  }),
          appView.options(),
          executorService,
          timing,
          DexProgramClass::getTypeName);
      timing.end();
      waveDone();
      tearDownCodeScanner(null, null, executorService, timing);
      LirConverter.rewriteLirWithLens(appView, timing, executorService);
      OptimizationInfoRemover.run(appView, executorService);
      appView.getTypeElementFactory().clearTypeElementsCache();
    }
  }

  @Override
  public void prepareForPrimaryOptimizationPass(
      GraphLens graphLensForPrimaryOptimizationPass, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    try (Timing t0 = timing.begin("Argument propagator")) {
      classesWithSingleCallerInlinedInstanceInitializers = ConcurrentHashMap.newKeySet();
      initializeCodeScanner(executorService, timing);
    }
  }

  /**
   * Called by {@link IRConverter} *before* the primary optimization pass to setup the scanner for
   * collecting argument information from the code objects.
   */
  public void initializeCodeScanner(ExecutorService executorService, Timing timing)
      throws ExecutionException {
    assert !appView.getSyntheticItems().hasPendingSyntheticClasses();
    try (Timing t0 = timing.begin("Initialize code scanner")) {
      reprocessingCriteriaCollection =
          new ArgumentPropagatorReprocessingCriteriaCollection(appView);
      effectivelyUnusedArgumentsAnalysis = new EffectivelyUnusedArgumentsAnalysis(appView);
      codeScanner =
          new ArgumentPropagatorCodeScanner(
              appView, effectivelyUnusedArgumentsAnalysis, reprocessingCriteriaCollection);

      ImmediateProgramSubtypingInfo immediateSubtypingInfo =
          ImmediateProgramSubtypingInfo.create(appView);
      List<Set<DexProgramClass>> stronglyConnectedProgramClasses =
          new ProgramClassesBidirectedGraph(appView, immediateSubtypingInfo)
              .computeStronglyConnectedComponents();
      Collection<VirtualRootMethodsResult> virtualRootMethodsResults =
          ThreadUtils.processItemsWithResultsThatMatches(
              stronglyConnectedProgramClasses,
              classes -> {
                // Disable argument propagation for methods that should not be optimized by setting
                // their method state to unknown.
                new ArgumentPropagatorUnoptimizableFieldsAndMethods(
                        appView,
                        immediateSubtypingInfo,
                        codeScanner.getFieldStates(),
                        codeScanner.getMethodStates())
                    .run(classes);

                // Compute the mapping from virtual methods to their root virtual method and the set
                // of monomorphic virtual methods.
                VirtualRootMethodsResult virtualRootMethodsResult =
                    new VirtualRootMethodsAnalysis(appView, immediateSubtypingInfo)
                        .computeVirtualRootMethods(classes);

                // Find the virtual methods in the strongly connected component that only have
                // monomorphic calls.
                effectivelyUnusedArgumentsAnalysis.initializeOptimizableVirtualMethods(classes);

                return virtualRootMethodsResult;
              },
              Objects::nonNull,
              appView.options().getThreadingModule(),
              executorService);
      for (VirtualRootMethodsResult result : virtualRootMethodsResults) {
        codeScanner.addMonomorphicVirtualMethods(result.getMonomorphicVirtualMethods());
        codeScanner.addVirtualRootMethods(result.getVirtualRootMethods());
      }
    }

    // Ensure determinism of monomorphic methods.
    appView.testing().checkDeterminism(codeScanner::dump);
  }

  /** Called by {@link IRConverter} prior to finalizing methods. */
  public void scan(
      ProgramMethod method, IRCode code, PrimaryMethodProcessor methodProcessor, Timing timing) {
    PathConstraintSupplier pathConstraintSupplier =
        new PathConstraintSupplier(
            appView,
            code,
            codeScanner.getFieldValueFactory(),
            codeScanner.getMethodParameterFactory());
    codeScanner.scan(
        method,
        code,
        methodProcessor,
        AbstractValueSupplier.shallow(),
        pathConstraintSupplier,
        timing);

    assert effectivelyUnusedArgumentsAnalysis != null;
    effectivelyUnusedArgumentsAnalysis.scan(method, code, pathConstraintSupplier, timing);

    if (mode.isInitial()) {
      assert reprocessingCriteriaCollection != null;
      reprocessingCriteriaCollection.analyzeArgumentUses(method, code, timing);
    }
  }

  @SuppressWarnings("ReferenceEquality")
  public void notifyMethodSingleCallerInlined(
      ProgramMethod method, ProgramMethod caller, MethodProcessor methodProcessor) {
    assert methodProcessor.isPrimaryMethodProcessor();
    if (!method.getDefinition().isInstanceInitializer()) {
      return;
    }
    if (caller.getDefinition().isInstanceInitializer()
        && caller.getHolder() == method.getHolder()) {
      return;
    }
    classesWithSingleCallerInlinedInstanceInitializers.add(method.getHolder());
  }

  public void publishDelayedReprocessingCriteria() {
    assert reprocessingCriteriaCollection != null;
    reprocessingCriteriaCollection.publishDelayedReprocessingCriteria();
  }

  @Override
  public void waveDone() {
    if (codeScanner != null) {
      codeScanner.waveDone();
    }
    publishDelayedReprocessingCriteria();
  }

  @Override
  public void updateAppliedLens(GraphLens newAppliedLens) {}

  public void transferArgumentInformation(ProgramMethod from, ProgramMethod to) {
    assert codeScanner != null;
    MethodStateCollectionByReference methodStates = codeScanner.getMethodStates();
    MethodState methodState = methodStates.remove(from);
    if (!methodState.isBottom()) {
      methodStates.addMethodState(appView, to, methodState);
    }
  }

  public void tearDownCodeScanner(
      PrimaryR8IRConverter converter,
      PostMethodProcessor.Builder postMethodProcessorBuilder,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    assert !appView.getSyntheticItems().hasPendingSyntheticClasses();
    assert mode.isFinal() || reprocessingCriteriaCollection.verifyNoDelayedReprocessingCriteria();

    timing.begin("Argument propagator");

    // Compute the strongly connected program components for parallel execution.
    timing.begin("Compute components");
    ImmediateProgramSubtypingInfo immediateSubtypingInfo =
        ImmediateProgramSubtypingInfo.create(appView);
    List<Set<DexProgramClass>> stronglyConnectedProgramComponents =
        new ProgramClassesBidirectedGraph(appView, immediateSubtypingInfo)
            .computeStronglyConnectedComponents();
    timing.end();

    // Set the optimization info on each method.
    Map<Set<DexProgramClass>, DexMethodSignatureSet> interfaceDispatchOutsideProgram =
        new ConcurrentHashMap<>();
    ProgramMethodSet prunedMethods =
        populateParameterOptimizationInfo(
            converter,
            immediateSubtypingInfo,
            stronglyConnectedProgramComponents,
            (stronglyConnectedProgramComponent, signature) ->
                interfaceDispatchOutsideProgram
                    .computeIfAbsent(
                        stronglyConnectedProgramComponent, ignoreKey(DexMethodSignatureSet::create))
                    .add(signature),
            postMethodProcessorBuilder,
            executorService,
            timing);

    // Using the computed optimization info, build a graph lens that describes the mapping from
    // methods with constant parameters to methods with the constant parameters removed.
    Set<DexProgramClass> affectedClasses = ConcurrentHashMap.newKeySet();
    ArgumentPropagatorGraphLens graphLens =
        new ArgumentPropagatorProgramOptimizer(
                appView, immediateSubtypingInfo, interfaceDispatchOutsideProgram)
            .run(stronglyConnectedProgramComponents, affectedClasses, executorService, timing);

    // Find all the code objects that need reprocessing.
    new ArgumentPropagatorMethodReprocessingEnqueuer(
            appView, prunedMethods, reprocessingCriteriaCollection)
        .enqueueAndPrepareMethodsForReprocessing(
            graphLens, postMethodProcessorBuilder, executorService, timing);
    reprocessingCriteriaCollection = null;

    removePrunedMethods(
        converter, postMethodProcessorBuilder, prunedMethods, executorService, timing);

    // Finally, apply the graph lens to the program (i.e., remove constant parameters from method
    // definitions).
    new ArgumentPropagatorApplicationFixer(appView, graphLens)
        .fixupApplication(affectedClasses, executorService, timing);

    timing.end();

    // Ensure determinism of method-to-reprocess set.
    if (postMethodProcessorBuilder != null) {
      appView.testing().checkDeterminism(postMethodProcessorBuilder::dump);
    }
    appView.notifyOptimizationFinished();
  }

  /**
   * Called by {@link IRConverter} *after* the primary optimization pass to populate the parameter
   * optimization info.
   */
  private ProgramMethodSet populateParameterOptimizationInfo(
      PrimaryR8IRConverter converter,
      ImmediateProgramSubtypingInfo immediateSubtypingInfo,
      List<Set<DexProgramClass>> stronglyConnectedProgramComponents,
      BiConsumer<Set<DexProgramClass>, DexMethodSignature> interfaceDispatchOutsideProgram,
      PostMethodProcessor.Builder postMethodProcessorBuilder,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    // Unset the scanner since all code objects have been scanned at this point.
    assert appView.isAllCodeProcessed();
    FieldStateCollection fieldStates = codeScanner.getFieldStates();
    MethodStateCollectionByReference methodStates = codeScanner.getMethodStates();
    InFlowComparator inFlowComparator = codeScanner.getInFlowComparator();
    if (mode.isInitial()) {
      appView.testing().argumentPropagatorEventConsumer.acceptCodeScannerResult(methodStates);
    }
    codeScanner = null;

    if (postMethodProcessorBuilder != null) {
      postMethodProcessorBuilder.rewrittenWithLens(appView);
    }

    timing.begin("Compute optimization info");
    new ArgumentPropagatorOptimizationInfoPropagator(
            appView,
            converter,
            immediateSubtypingInfo,
            fieldStates,
            methodStates,
            inFlowComparator,
            stronglyConnectedProgramComponents,
            interfaceDispatchOutsideProgram)
        .propagateOptimizationInfo(
            classesWithSingleCallerInlinedInstanceInitializers, executorService, timing);
    classesWithSingleCallerInlinedInstanceInitializers = null;

    ProgramMethodSet prunedMethods =
        new ArgumentPropagatorOptimizationInfoPopulator(
                appView,
                converter,
                effectivelyUnusedArgumentsAnalysis,
                fieldStates,
                methodStates,
                postMethodProcessorBuilder)
            .populateOptimizationInfo(executorService, timing);
    timing.end();

    timing.begin("Compute unused arguments");
    effectivelyUnusedArgumentsAnalysis.computeEffectivelyUnusedArguments(prunedMethods);
    effectivelyUnusedArgumentsAnalysis = null;
    timing.end();

    return prunedMethods;
  }

  private void removePrunedMethods(
      PrimaryR8IRConverter converter,
      PostMethodProcessor.Builder postMethodProcessorBuilder,
      ProgramMethodSet prunedMethods,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    if (prunedMethods.isEmpty()) {
      return;
    }
    Map<DexProgramClass, ProgramMethodSet> prunedMethodsPerClass = new IdentityHashMap<>();
    prunedMethods.forEach(
        prunedMethod ->
            prunedMethodsPerClass
                .computeIfAbsent(prunedMethod.getHolder(), ignoreKey(ProgramMethodSet::create))
                .add(prunedMethod));
    Set<DexType> prunedClasses = new ReferenceOpenHashSet<>();
    prunedMethodsPerClass.forEach(
        (clazz, prunedMethodsInClass) -> {
          clazz.getMethodCollection().removeMethods(prunedMethodsInClass.toDefinitionSet());
          if (mode.isFinal()
              && !clazz.hasMethodsOrFields()
              && appView.getSyntheticItems().isSyntheticMethod(clazz)) {
            prunedClasses.add(clazz.getType());
          }
        });
    if (mode.isInitial()) {
      for (ProgramMethod prunedMethod : prunedMethods) {
        converter.onMethodPruned(prunedMethod);
        postMethodProcessorBuilder.remove(prunedMethod, appView.graphLens());
      }
      converter.pruneItems(executorService);
    } else {
      DirectMappedDexApplication prunedApp =
          prunedClasses.isEmpty()
              ? appView.app().asDirect()
              : appView
                  .app()
                  .asDirect()
                  .builder()
                  .removeProgramClasses(clazz -> prunedClasses.contains(clazz.getType()))
                  .build(timing);
      PrunedItems.Builder prunedItemsBuilder =
          PrunedItems.builder().setPrunedApp(prunedApp).addRemovedClasses(prunedClasses);
      for (ProgramMethod prunedMethod : prunedMethods) {
        prunedItemsBuilder.addRemovedMethod(prunedMethod.getReference());
      }
      appView.pruneItems(prunedItemsBuilder.build(), executorService, timing);
    }
  }

  @Override
  public GraphLens getAppliedGraphLens() {
    // TODO(b/551864566): ArgumentPropagator should not have to be run first.
    return appView.graphLens();
  }

  @Override
  public void irAnalysis(
      ProgramMethod method, IRCode code, MethodProcessor methodProcessor, Timing timing) {
    if (methodProcessor.isPrimaryMethodProcessor()) {
      scan(method, code, methodProcessor.asPrimaryMethodProcessor(), timing);
    }
  }

  @Override
  public void rewriteWithLens() {
    // TODO(b/551864566): ArgumentPropagator should not have to be run first.
  }

  @Override
  public void apply(
      AppView<AppInfoWithLiveness> appView,
      PrimaryR8IRConverter converter,
      PostMethodProcessor.Builder postMethodProcessorBuilder,
      ExecutorService executorService,
      OptimizationFeedbackDelayed feedback,
      Timing timing)
      throws ExecutionException {
    // TODO(b/551864566): Should assert the appliedGraphLens is correct.
    tearDownCodeScanner(converter, postMethodProcessorBuilder, executorService, timing);
  }

  /**
   * Called by {@link IRConverter} at the end of a wave if a method is pruned by an optimization.
   *
   * <p>We only prune (1) direct single caller methods and (2) isX()/asX() virtual method overrides.
   * For (2), we always transfer the argument information for the isX()/asX() method to its parent
   * method using {@link #transferArgumentInformation(ProgramMethod, ProgramMethod)}, which unsets
   * the argument information for the override.
   *
   * <p>Therefore, we assert that we only find a method state for direct methods.
   */
  @Override
  public void onMethodPruned(ProgramMethod method) {
    if (codeScanner != null) {
      MethodState methodState = codeScanner.getMethodStates().removeOrElse(method, null);
      assert methodState == null
          || method.getDefinition().belongsToDirectPool()
          || method.getAccessFlags().wasPrivate();
    }
    if (effectivelyUnusedArgumentsAnalysis != null) {
      effectivelyUnusedArgumentsAnalysis.onMethodPruned(method);
    }
  }

  @Override
  public void onMethodCodePruned(ProgramMethod method) {
    assert effectivelyUnusedArgumentsAnalysis != null;
    effectivelyUnusedArgumentsAnalysis.onMethodCodePruned(method);
  }
}
