// Copyright (c) 2016, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.conversion;

import com.android.tools.r8.contexts.CompilationContext.MethodProcessingContext;
import com.android.tools.r8.graph.AppInfo;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.Code;
import com.android.tools.r8.graph.DefaultInstanceInitializerCode;
import com.android.tools.r8.graph.DexClassAndMethod;
import com.android.tools.r8.graph.DexEncodedMethod;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.graph.PrunedItems;
import com.android.tools.r8.graph.bytecodemetadata.BytecodeMetadataProvider;
import com.android.tools.r8.graph.proto.RewrittenPrototypeDescription;
import com.android.tools.r8.ir.analysis.constant.SparseConditionalConstantPropagation;
import com.android.tools.r8.ir.analysis.fieldaccess.FieldAccessAnalysis;
import com.android.tools.r8.ir.analysis.fieldvalueanalysis.InstanceFieldValueAnalysis;
import com.android.tools.r8.ir.analysis.fieldvalueanalysis.StaticFieldValueAnalysis;
import com.android.tools.r8.ir.analysis.fieldvalueanalysis.StaticFieldValues;
import com.android.tools.r8.ir.code.BasicBlock;
import com.android.tools.r8.ir.code.IRCode;
import com.android.tools.r8.ir.code.InstructionIterator;
import com.android.tools.r8.ir.code.NumberGenerator;
import com.android.tools.r8.ir.code.Value;
import com.android.tools.r8.ir.conversion.MethodConversionOptions.MutableMethodConversionOptions;
import com.android.tools.r8.ir.conversion.finalizer.IRFinalizer;
import com.android.tools.r8.ir.conversion.finalizer.IRToDexFinalizer;
import com.android.tools.r8.ir.conversion.passes.ArrayConstructionSimplifier;
import com.android.tools.r8.ir.conversion.passes.AssumeRemover;
import com.android.tools.r8.ir.conversion.passes.AtomicFieldUpdaterOptimizer;
import com.android.tools.r8.ir.conversion.passes.AtomicUpdaterInitializationRemover;
import com.android.tools.r8.ir.conversion.passes.BranchSimplifier;
import com.android.tools.r8.ir.conversion.passes.ClassGetNameOptimizer;
import com.android.tools.r8.ir.conversion.passes.CodeRewriterPass;
import com.android.tools.r8.ir.conversion.passes.CodeRewriterPassCollection;
import com.android.tools.r8.ir.conversion.passes.CommonSubexpressionElimination;
import com.android.tools.r8.ir.conversion.passes.DexConstantOptimizer;
import com.android.tools.r8.ir.conversion.passes.FilledNewArrayRewriter;
import com.android.tools.r8.ir.conversion.passes.KnownArrayLengthRewriter;
import com.android.tools.r8.ir.conversion.passes.KotlinInlineMarkerRewriter;
import com.android.tools.r8.ir.conversion.passes.KotlinValueClassUnboxBoxOptimizer;
import com.android.tools.r8.ir.conversion.passes.MergeBranches;
import com.android.tools.r8.ir.conversion.passes.MoveResultRewriter;
import com.android.tools.r8.ir.conversion.passes.NaturalIntLoopOptimizer;
import com.android.tools.r8.ir.conversion.passes.ParentConstructorHoistingCodeRewriter;
import com.android.tools.r8.ir.conversion.passes.RedundantConstNumberRemover;
import com.android.tools.r8.ir.conversion.passes.SplitBranch;
import com.android.tools.r8.ir.conversion.passes.SplitIntSwitch;
import com.android.tools.r8.ir.conversion.passes.SplitReturnRewriter;
import com.android.tools.r8.ir.conversion.passes.StringConcatCreator;
import com.android.tools.r8.ir.conversion.passes.StringConcatOptimizer;
import com.android.tools.r8.ir.conversion.passes.StringConcatRemover;
import com.android.tools.r8.ir.conversion.passes.StringSwitchConverter;
import com.android.tools.r8.ir.conversion.passes.StringSwitchRemover;
import com.android.tools.r8.ir.conversion.passes.ThrowCatchOptimizer;
import com.android.tools.r8.ir.conversion.passes.TrivialCheckCastAndInstanceOfRemover;
import com.android.tools.r8.ir.conversion.passes.TrivialPhiSimplifier;
import com.android.tools.r8.ir.conversion.passes.UnusedComposableArgumentSimplifier;
import com.android.tools.r8.ir.conversion.passes.intlongarithmetic.IntLongArithmeticRewriter;
import com.android.tools.r8.ir.desugar.CfInstructionDesugaringCollectionSupplier;
import com.android.tools.r8.ir.desugar.typeswitch.TypeSwitchIRRewriter;
import com.android.tools.r8.ir.optimize.AssertionErrorTwoArgsConstructorRewriter;
import com.android.tools.r8.ir.optimize.AssertionsRewriter;
import com.android.tools.r8.ir.optimize.AssumeInserter;
import com.android.tools.r8.ir.optimize.CheckNotNullConverter;
import com.android.tools.r8.ir.optimize.ClassInitializerDefaultsOptimization;
import com.android.tools.r8.ir.optimize.ClassInitializerDefaultsOptimization.ClassInitializerDefaultsResult;
import com.android.tools.r8.ir.optimize.ConstantCanonicalizer;
import com.android.tools.r8.ir.optimize.DeadCodeRemover;
import com.android.tools.r8.ir.optimize.Devirtualizer;
import com.android.tools.r8.ir.optimize.DynamicTypeOptimization;
import com.android.tools.r8.ir.optimize.IdempotentFunctionCallCanonicalizer;
import com.android.tools.r8.ir.optimize.Inliner;
import com.android.tools.r8.ir.optimize.Inliner.ConstraintWithTarget;
import com.android.tools.r8.ir.optimize.RedundantLoadAndStoreElimination;
import com.android.tools.r8.ir.optimize.ReflectionOptimizer;
import com.android.tools.r8.ir.optimize.RemoveVerificationErrorForUnknownReturnedValues;
import com.android.tools.r8.ir.optimize.ServiceLoaderRewriter;
import com.android.tools.r8.ir.optimize.ShareFieldGetInstructions;
import com.android.tools.r8.ir.optimize.SimplifyDebugLocal;
import com.android.tools.r8.ir.optimize.api.InstanceInitializerOutliner;
import com.android.tools.r8.ir.optimize.classinliner.ClassInliner;
import com.android.tools.r8.ir.optimize.enums.EnumSwitchMapRewriter;
import com.android.tools.r8.ir.optimize.enums.EnumValueOptimizer;
import com.android.tools.r8.ir.optimize.info.CallSiteOptimizationInfo;
import com.android.tools.r8.ir.optimize.info.MethodOptimizationInfo;
import com.android.tools.r8.ir.optimize.info.MethodOptimizationInfoCollector;
import com.android.tools.r8.ir.optimize.info.OptimizationFeedback;
import com.android.tools.r8.ir.optimize.info.OptimizationFeedbackDelayed;
import com.android.tools.r8.ir.optimize.info.OptimizationFeedbackSimple;
import com.android.tools.r8.ir.optimize.info.field.InstanceFieldInitializationInfoCollection;
import com.android.tools.r8.ir.optimize.membervaluepropagation.D8MemberValuePropagation;
import com.android.tools.r8.ir.optimize.membervaluepropagation.MemberValuePropagation;
import com.android.tools.r8.ir.optimize.membervaluepropagation.R8MemberValuePropagation;
import com.android.tools.r8.ir.optimize.outliner.ReprocessingOptimizationCollection;
import com.android.tools.r8.ir.optimize.string.StringBuilderAppendOptimizer;
import com.android.tools.r8.lightir.IR2LirConverter;
import com.android.tools.r8.lightir.Lir2IRConverter;
import com.android.tools.r8.lightir.LirCode;
import com.android.tools.r8.lightir.LirStrategy;
import com.android.tools.r8.lightir.LirStrategy.ExternalPhisStrategy;
import com.android.tools.r8.lightir.PhiInInstructionsStrategy;
import com.android.tools.r8.naming.IdentifierNameStringMarker;
import com.android.tools.r8.optimize.argumentpropagation.ArgumentPropagatorIROptimizer;
import com.android.tools.r8.shaking.AppInfoWithLiveness;
import com.android.tools.r8.shaking.LibraryMethodOverrideAnalysis;
import com.android.tools.r8.utils.DescriptorUtils;
import com.android.tools.r8.utils.ExceptionUtils;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.InternalOptions.InlinerOptions;
import com.android.tools.r8.utils.InternalOptions.NeverMergeGroup;
import com.android.tools.r8.utils.StringDiagnostic;
import com.android.tools.r8.utils.ThreadUtils;
import com.android.tools.r8.utils.collections.ProgramMethodSet;
import com.android.tools.r8.utils.internal.Action;
import com.android.tools.r8.utils.internal.exceptions.Unreachable;
import com.android.tools.r8.utils.timing.Timing;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

public class IRConverter {

  public final AppView<?> appView;

  protected final CodeRewriterPassCollection initialRewriterPassCollection;
  protected final CodeRewriterPassCollection rewriterPassCollection;
  public final ReprocessingOptimizationCollection reprocessingOptimizationCollection;
  protected final ClassInitializerDefaultsOptimization classInitializerDefaultsOptimization;
  protected final CfInstructionDesugaringCollectionSupplier instructionDesugaring;
  protected FieldAccessAnalysis fieldAccessAnalysis;
  protected final LibraryMethodOverrideAnalysis libraryMethodOverrideAnalysis;
  protected final IdempotentFunctionCallCanonicalizer idempotentFunctionCallCanonicalizer;
  private final ClassInliner classInliner;
  protected final InternalOptions options;
  public final MemberValuePropagation<?> memberValuePropagation;
  private final LensCodeRewriter lensCodeRewriter;
  protected final Inliner inliner;
  protected final IdentifierNameStringMarker identifierNameStringMarker;
  private final Devirtualizer devirtualizer;
  protected final TypeSwitchIRRewriter typeSwitchIRRewriter;
  protected final RemoveVerificationErrorForUnknownReturnedValues
      removeVerificationErrorForUnknownReturnedValues;

  public final AssumeInserter assumeInserter;
  private final DynamicTypeOptimization dynamicTypeOptimization;

  public final DeadCodeRemover deadCodeRemover;

  private final MethodOptimizationInfoCollector methodOptimizationInfoCollector;

  protected final OptimizationFeedbackDelayed delayedOptimizationFeedback =
      new OptimizationFeedbackDelayed();
  protected final OptimizationFeedback simpleOptimizationFeedback =
      OptimizationFeedbackSimple.getInstance();

  protected List<Action> onWaveDoneActions = null;
  protected final PrunedItems.ConcurrentBuilder prunedItemsBuilder =
      PrunedItems.concurrentBuilder();

  protected final NeverMergeGroup<DexString> neverMerge;
  // Use AtomicBoolean to satisfy TSAN checking (see b/153714743).
  AtomicBoolean seenNotNeverMergePrefix = new AtomicBoolean();
  AtomicBoolean seenNeverMergePrefix = new AtomicBoolean();
  String conflictingPrefixesErrorMessage = null;

  /**
   * The argument `appView` is used to determine if whole program optimizations are allowed or not
   * (i.e., whether we are running R8). See {@link AppView#enableWholeProgramOptimizations()}.
   */
  public IRConverter(AppView<?> appView) {
    assert appView.options() != null;
    assert appView.options().programConsumer != null;
    this.appView = appView;
    this.options = appView.options();
    this.initialRewriterPassCollection = createInitialIRCodeRewriterPassCollection();
    this.rewriterPassCollection = createMainIRCodeRewriterPassCollection();
    this.classInitializerDefaultsOptimization =
        new ClassInitializerDefaultsOptimization(appView, this);
    this.deadCodeRemover = new DeadCodeRemover(appView);
    this.idempotentFunctionCallCanonicalizer = new IdempotentFunctionCallCanonicalizer(appView);
    this.neverMerge =
        options.neverMerge.map(
            prefix ->
                options.itemFactory.createString(
                    "L" + DescriptorUtils.getInternalNameFromJavaName(prefix)));
    if (options.getLibraryDesugaringOptions().isDesugaredLibraryCompilation()) {
      // Specific L8 Settings, performs all desugaring including L8 specific desugaring.
      //
      // The following desugarings are required for L8 specific desugaring:
      // - DesugaredLibraryRetargeter for retarget core library members.
      // - InterfaceMethodRewriter for emulated interfaces,
      // - Lambda desugaring since interface method desugaring does not support invoke-custom
      //   rewriting,
      // - DesugaredLibraryAPIConverter to duplicate APIs.
      //
      // The following desugaring are present so all desugaring is performed cf to cf in L8, and
      // the second L8 phase can just run with Desugar turned off:
      // - InterfaceMethodRewriter for non L8 specific interface method desugaring,
      // - twr close resource desugaring,
      // - nest based access desugaring,
      // - invoke-special desugaring.
      assert options.desugarState.isOn();
      this.instructionDesugaring = CfInstructionDesugaringCollectionSupplier.createForL8(appView);
      this.dynamicTypeOptimization = null;
      this.classInliner = null;
      this.fieldAccessAnalysis = null;
      this.libraryMethodOverrideAnalysis = null;
      this.inliner = null;
      this.memberValuePropagation = null;
      this.lensCodeRewriter = null;
      this.identifierNameStringMarker = null;
      this.devirtualizer = null;
      this.methodOptimizationInfoCollector = null;
      this.typeSwitchIRRewriter = null;
      this.assumeInserter = null;
      this.removeVerificationErrorForUnknownReturnedValues = null;
      this.reprocessingOptimizationCollection = ReprocessingOptimizationCollection.createEmpty();
      return;
    }
    this.instructionDesugaring =
        appView.enableWholeProgramOptimizations()
            ? CfInstructionDesugaringCollectionSupplier.empty()
            : CfInstructionDesugaringCollectionSupplier.createForD8(appView);
    removeVerificationErrorForUnknownReturnedValues =
        (appView.options().apiModelingOptions().isApiModelingEnabled()
                && appView.options().canHaveVerifyErrorForUnknownUnusedReturnValue())
            ? new RemoveVerificationErrorForUnknownReturnedValues(appView)
            : null;
    if (appView.enableWholeProgramOptimizations() && appView.appInfo().hasLiveness()) {
      AppView<AppInfoWithLiveness> appViewWithLiveness = appView.withLiveness();
      assumeInserter = new AssumeInserter(appViewWithLiveness);
      this.lensCodeRewriter = new LensCodeRewriter(appViewWithLiveness);
      this.inliner =
          options.inlinerOptions().isEnabled()
              ? new Inliner(appViewWithLiveness, this, lensCodeRewriter)
              : null;
      this.classInliner =
          options.enableClassInlining && inliner != null
              ? new ClassInliner(appViewWithLiveness, inliner)
              : null;
      this.dynamicTypeOptimization = new DynamicTypeOptimization(appViewWithLiveness);
      this.fieldAccessAnalysis = new FieldAccessAnalysis(appViewWithLiveness);
      this.libraryMethodOverrideAnalysis =
          options.enableTreeShakingOfLibraryMethodOverrides
              ? new LibraryMethodOverrideAnalysis(appViewWithLiveness)
              : null;
      this.typeSwitchIRRewriter = TypeSwitchIRRewriter.create(appViewWithLiveness);
      this.memberValuePropagation = new R8MemberValuePropagation(appViewWithLiveness);
      this.methodOptimizationInfoCollector =
          new MethodOptimizationInfoCollector(appViewWithLiveness, this);
      this.reprocessingOptimizationCollection =
          ReprocessingOptimizationCollection.create(appViewWithLiveness);
      if (options.isMinifying()) {
        this.identifierNameStringMarker = new IdentifierNameStringMarker(appViewWithLiveness);
      } else {
        this.identifierNameStringMarker = null;
      }
      this.devirtualizer =
          options.enableDevirtualization ? new Devirtualizer(appViewWithLiveness) : null;
    } else {
      AppView<AppInfo> appViewWithoutClassHierarchy =
          appView.enableWholeProgramOptimizations()
              ? appView.unsafeWithoutClassHierarchy()
              : appView.withoutClassHierarchy();
      this.assumeInserter = null;
      this.classInliner = null;
      this.dynamicTypeOptimization = null;
      this.fieldAccessAnalysis = null;
      this.libraryMethodOverrideAnalysis = null;
      this.inliner = null;
      this.memberValuePropagation =
          options.isGeneratingDex()
              ? new D8MemberValuePropagation(appViewWithoutClassHierarchy)
              : null;
      this.lensCodeRewriter = null;
      this.identifierNameStringMarker = null;
      this.devirtualizer = null;
      this.methodOptimizationInfoCollector = null;
      this.typeSwitchIRRewriter = null;
      this.reprocessingOptimizationCollection = ReprocessingOptimizationCollection.createEmpty();
    }
  }

  public CodeRewriterPassCollection createInitialIRCodeRewriterPassCollection() {
    List<CodeRewriterPass<?>> passes = new ArrayList<>();
    if (!options.getTestingOptions().isSupportedLirPhase()) {
      passes.add(new StringSwitchConverter(appView));
    }
    // The same is true for StringConcat (and also applies to CF).
    if (appView.options().enableStringConcatInstruction
        && (!options.getTestingOptions().isSupportedLirPhase()
            || options.isGeneratingClassFiles())) {
      passes.add(new StringConcatCreator(appView));
    }
    if (options.canHaveArtStringNewInitBug()) {
      passes.add(new TrivialPhiSimplifier(appView));
    }
    passes.add(new SimplifyDebugLocal(appView));
    passes.add(new AtomicUpdaterInitializationRemover(appView));
    if (AssertionsRewriter.isEnabled(options)) {
      passes.add(new AssertionsRewriter(appView));
    }
    return CodeRewriterPassCollection.create(passes);
  }

  public CodeRewriterPassCollection createMainIRCodeRewriterPassCollection() {
    List<CodeRewriterPass<?>> passes = new ArrayList<>();
    if (appView.hasClassHierarchy()) {
      passes.add(new KotlinValueClassUnboxBoxOptimizer(appView));
    } else {
      passes.add(new KotlinInlineMarkerRewriter(appView.withoutClassHierarchy()));
    }
    passes.add(new TrivialCheckCastAndInstanceOfRemover(appView));
    passes.add(new EnumValueOptimizer(appView));
    passes.add(new KnownArrayLengthRewriter(appView));
    passes.add(new CommonSubexpressionElimination(appView));
    passes.add(new ArrayConstructionSimplifier(appView));
    passes.add(new MoveResultRewriter(appView));
    passes.add(new SplitIntSwitch(appView));
    passes.add(new SparseConditionalConstantPropagation(appView));
    // NaturalIntLoopOptimizer should generally run after KnownArrayLengthRewriter and
    // SparseConditionalConstantPropagation so that expressions such as array.length - 1 has been
    // optimized into a constant.
    passes.add(new NaturalIntLoopOptimizer(appView));
    passes.add(new ThrowCatchOptimizer(appView));
    passes.add(new BranchSimplifier(appView));
    passes.add(new SplitBranch(appView));
    passes.add(new MergeBranches(appView));
    passes.add(new RedundantConstNumberRemover(appView));
    if (appView.options().isRelease()) {
      passes.add(new RedundantLoadAndStoreElimination(appView));
    }
    // Run after RedundantLoadAndStoreElimination so that there are fewer StringBuilder SSA values.
    passes.add(new StringBuilderAppendOptimizer(appView));
    passes.add(new IntLongArithmeticRewriter(appView));
    passes.add(new ServiceLoaderRewriter(appView));
    if (appView.options().isRelease()) {
      passes.add(new SplitReturnRewriter(appView));
    }
    passes.add(new ShareFieldGetInstructions(appView));
    if (appView.options().enableStringConcatInstruction) {
      passes.add(new StringConcatOptimizer(appView));
    }
    if (appView.hasClassHierarchy() && appView.getAtomicFieldUpdaterInstrumentorInfo() != null) {
      passes.add(new AtomicFieldUpdaterOptimizer(appView.withClassHierarchy()));
    }
    return CodeRewriterPassCollection.create(passes);
  }

  public IRConverter(AppInfo appInfo) {
    this(AppView.createForD8(appInfo));
  }

  public Inliner getInliner() {
    return inliner;
  }

  /**
   * Clears the assume info that is conditional on the value of invoke arguments after the first
   * optimization pass. This avoids the need to lens rewrite the conditions (e.g., due to unused
   * argument removal, constant argument removal, or enum unboxing). This also avoids that the
   * application of conditional assume rules become somewhat arbitrary, due to the fact that only a
   * subset of the program methods are reprocessed in the second optimization pass.
   */
  public void unsetConditionalAssumeRules() {
    appView.getAssumeInfoCollection().unsetConditionalAssumeRules();
  }

  public void unsetFieldAccessAnalysis() {
    fieldAccessAnalysis = null;
  }

  private boolean needsIRConversion(
      ProgramMethod method, MutableMethodConversionOptions conversionOptions) {
    if (method.getDefinition().getCode().isThrowNullCode()) {
      return false;
    }
    if (appView.enableWholeProgramOptimizations()) {
      return true;
    }
    if (options.testing.forceIRForCfToCfDesugar) {
      return true;
    }
    if (method.getDefinition().getCode().isCfCode()) {
      return !conversionOptions.isGeneratingClassFiles();
    } else {
      assert method.getDefinition().getCode().isDexCode();
      if (options.passthroughDexCode) {
        // When dex-to-dex optimizations are enabled, avoid exploding debug info by not committing
        // code that was not subject to the optimizations we were looking to apply.
        assert DexToDexCodeOptimizations.shouldOptimize(appView, method);
        if (!options.shouldOutputMappingFile()) {
          conversionOptions.setBranchSimplificationRequired();
        }
      }
      return true;
    }
  }

  protected void workaroundAbstractMethodOnNonAbstractClassVerificationBug(
      ExecutorService executorService) throws ExecutionException {
    if (!options.canHaveDalvikAbstractMethodOnNonAbstractClassVerificationBug()) {
      return;
    }
    assert delayedOptimizationFeedback.noUpdatesLeft();
    ThreadUtils.processItems(
        appView.appInfo().classes(),
        clazz -> {
          if (!clazz.isAbstract()) {
            clazz.forEachProgramMethodMatching(
                DexEncodedMethod::isAbstract, method -> method.convertToThrowNullMethod(appView));
          }
        },
        appView.options().getThreadingModule(),
        executorService);
  }

  public void addWaveDoneAction(Action action) {
    if (!appView.enableWholeProgramOptimizations()) {
      throw new Unreachable("addWaveDoneAction() should never be used in D8.");
    }
    if (!isInWave()) {
      throw new Unreachable("Attempt to call addWaveDoneAction() outside of wave.");
    }
    onWaveDoneActions.add(action);
  }

  public boolean isInWave() {
    return onWaveDoneActions != null;
  }

  /**
   * This will replace the Dex code in the method with the Dex code generated from the provided IR.
   *
   * <p>This method is *only* intended for testing, where tests manipulate the IR and need runnable
   * Dex code.
   *
   * @param code the IR code for the method
   */
  public void replaceCodeForTesting(IRCode code) {
    ProgramMethod method = code.context();
    assert code.isConsistentSSA(appView);
    Timing timing = Timing.empty();
    deadCodeRemover.run(code, timing);
    method.setCode(
        new IRToDexFinalizer(appView, deadCodeRemover)
            .finalizeCode(code, BytecodeMetadataProvider.empty(), timing),
        appView);
  }

  public void optimizeSynthesizedMethods(
      List<ProgramMethod> programMethods,
      MethodProcessorEventConsumer eventConsumer,
      Function<ProgramMethod, MutableMethodConversionOptions> conversionOptions,
      ExecutorService executorService)
      throws ExecutionException {
    // Process the generated class, but don't apply any outlining.
    ProgramMethodSet methods = ProgramMethodSet.create(programMethods::forEach);
    processMethodsConcurrently(methods, eventConsumer, conversionOptions, executorService);
  }

  public void processClassesConcurrently(
      Collection<DexProgramClass> classes,
      MethodProcessorEventConsumer eventConsumer,
      Function<ProgramMethod, MutableMethodConversionOptions> conversionOptions,
      ExecutorService executorService)
      throws ExecutionException {
    ProgramMethodSet wave = ProgramMethodSet.create();
    for (DexProgramClass clazz : classes) {
      clazz.forEachProgramMethod(wave::add);
    }
    processMethodsConcurrently(wave, eventConsumer, conversionOptions, executorService);
  }

  public void processMethodsConcurrently(
      ProgramMethodSet wave,
      MethodProcessorEventConsumer eventConsumer,
      Function<ProgramMethod, MutableMethodConversionOptions> conversionOptions,
      ExecutorService executorService)
      throws ExecutionException {
    if (!wave.isEmpty()) {
      OneTimeMethodProcessor methodProcessor =
          OneTimeMethodProcessor.create(wave, eventConsumer, appView);
      methodProcessor.forEachWaveWithExtension(
          (method, methodProcessingContext) ->
              processDesugaredMethod(
                  method,
                  delayedOptimizationFeedback,
                  methodProcessor,
                  methodProcessingContext,
                  conversionOptions.apply(method),
                  Timing.empty()),
          appView.options().getThreadingModule(),
          executorService);
      delayedOptimizationFeedback.updateVisibleOptimizationInfo();
    }
  }

  // TODO(b/140766440): Make this receive a list of CodeOptimizations to conduct.
  public Timing processDesugaredMethod(
      ProgramMethod method,
      OptimizationFeedback feedback,
      MethodProcessor methodProcessor,
      MethodProcessingContext methodProcessingContext,
      MutableMethodConversionOptions conversionOptions,
      Timing timing) {
    DexEncodedMethod definition = method.getDefinition();
    Code code = definition.getCode();
    if (code != null) {
      return rewriteDesugaredCode(
          method, feedback, methodProcessor, methodProcessingContext, conversionOptions, timing);
    } else {
      // Mark abstract methods as processed as well.
      definition.markProcessed(ConstraintWithTarget.NEVER);
    }
    return timing;
  }

  private static void invertConditionalsForTesting(IRCode code) {
    for (BasicBlock block : code.blocks) {
      if (block.exit().isIf()) {
        block.exit().asIf().invert();
      }
    }
  }

  Timing rewriteDesugaredCode(
      ProgramMethod method,
      OptimizationFeedback feedback,
      MethodProcessor methodProcessor,
      MethodProcessingContext methodProcessingContext,
      MutableMethodConversionOptions conversionOptions,
      Timing timing) {
    return ExceptionUtils.withOriginAndPositionAttachmentHandler(
        method,
        () ->
            rewriteDesugaredCodeInternal(
                method,
                feedback,
                methodProcessor,
                methodProcessingContext,
                conversionOptions,
                timing));
  }

  protected Timing rewriteDesugaredCodeInternal(
      ProgramMethod method,
      OptimizationFeedback feedback,
      MethodProcessor methodProcessor,
      MethodProcessingContext methodProcessingContext,
      MutableMethodConversionOptions conversionOptions,
      Timing timing) {
    if (options.verbose) {
      options.reporter.info(new StringDiagnostic("Processing: " + method.toSourceString()));
    }
    if (options.testing.hookInIrConversion != null) {
      options.testing.hookInIrConversion.run();
    }

    if (!needsIRConversion(method, conversionOptions) || options.skipIR) {
      feedback.markProcessed(method.getDefinition(), ConstraintWithTarget.NEVER);
      return timing;
    }

    IRCode code = method.buildIR(appView, conversionOptions);
    if (code == null) {
      feedback.markProcessed(method.getDefinition(), ConstraintWithTarget.NEVER);
      return timing;
    }
    return optimize(
        code, feedback, conversionOptions, methodProcessor, methodProcessingContext, timing);
  }

  // TODO(b/140766440): Convert all sub steps an implementer of CodeOptimization
  Timing optimize(
      IRCode code,
      OptimizationFeedback feedback,
      MethodConversionOptions methodConversionOptions,
      MethodProcessor methodProcessor,
      MethodProcessingContext methodProcessingContext,
      Timing timing) {
    ProgramMethod context = code.context();
    DexEncodedMethod method = context.getDefinition();
    DexProgramClass holder = context.getHolder();
    assert holder != null;

    String previous = printMethod(code, "Initial IR (SSA)", null);

    if (options.testing.irModifier != null) {
      options.testing.irModifier.accept(code, appView);
    }

    if (options.testing.forceThrowInConvert) {
      throw new RuntimeException("Forcing compilation failure for testing");
    }

    if (lensCodeRewriter != null) {
      timing.begin("Lens rewrite");
      lensCodeRewriter.rewrite(code, context, methodProcessor);
      timing.end();
      previous = printMethod(code, "IR after lens code rewriting (SSA)", previous);
    }

    boolean isDebugMode = options.debug || context.isReachabilitySensitive();
    assert !method.isProcessed() || !isDebugMode
        : "Method already processed: "
            + context.toSourceString()
            + System.lineSeparator()
            + ExceptionUtils.getMainStackTrace();
    assert !method.isProcessed()
            || !appView.enableWholeProgramOptimizations()
            || appView.getKeepInfo(context).isReprocessingAllowed(options, context)
        : "Unexpected reprocessing of method: " + context.toSourceString();

    // This is the first point in time where we can assert that the types are sound. If this
    // assert fails, then the types that we have inferred are unsound, or the method does not type
    // check. In the latter case, the type checker should be extended to detect the issue such that
    // we will return with a throw-null method above.
    assert code.isConsistentSSA(appView);

    if (shouldPassThrough(context)) {
      // If the code is pass through, do not finalize by overwriting the existing code.
      assert appView.enableWholeProgramOptimizations();
      timing.begin("Collect optimization info");
      collectOptimizationInfo(
          context,
          code,
          ClassInitializerDefaultsResult.empty(),
          feedback,
          methodProcessor,
          BytecodeMetadataProvider.builder(),
          timing);
      timing.end();
      markProcessed(code, feedback);
      return timing;
    }

    if (methodConversionOptions.shouldFinalizeAfterLensCodeRewriter()) {
      deadCodeRemover.run(code, timing);
      timing.begin("Finalize IR");
      finalizeIR(code, feedback, BytecodeMetadataProvider.empty(), timing, previous);
      timing.end();
      return timing;
    }

    initialRewriterPassCollection.run(
        code, methodProcessor, methodProcessingContext, timing, previous, options);

    timing.begin("Run proto shrinking tasks");
    appView.withGeneratedExtensionRegistryShrinker(shrinker -> shrinker.rewriteCode(method, code));
    previous = printMethod(code, "IR after generated extension registry shrinking (SSA)", previous);

    appView.withGeneratedMessageLiteShrinker(shrinker -> shrinker.run(code));
    timing.end();
    previous = printMethod(code, "IR after generated message lite shrinking (SSA)", previous);

    if (memberValuePropagation != null) {
      timing.begin("Propagate member values");
      memberValuePropagation.run(code);
      timing.end();
      previous = printMethod(code, "IR after member-value propagation (SSA)", previous);
    }

    timing.begin("Remove switch maps");
    new EnumSwitchMapRewriter(appView).run(code, methodProcessor, methodProcessingContext, timing);
    timing.end();
    previous = printMethod(code, "IR after enum-switch optimization (SSA)", previous);

    new InstanceInitializerOutliner(appView)
        .run(code, methodProcessor, methodProcessingContext, timing);
    previous = printMethod(code, "IR after instance initializer outlining (SSA)", previous);

    // Update the IR code if collected call site optimization info has something useful.
    // While aggregation of parameter information at call sites would be more precise than static
    // types, those could be still less precise at one single call site, where specific arguments
    // will be passed during (double) inlining. Instead of adding assumptions and removing invalid
    // ones, it's better not to insert assumptions for inlinee in the beginning.
    CallSiteOptimizationInfo callSiteOptimizationInfo =
        context.getOptimizationInfo().getArgumentInfos();
    if (callSiteOptimizationInfo.isConcreteCallSiteOptimizationInfo() && appView.hasLiveness()) {
      ArgumentPropagatorIROptimizer.optimize(
          appView.withLiveness(),
          code,
          callSiteOptimizationInfo.asConcreteCallSiteOptimizationInfo());
    }

    if (assumeInserter != null) {
      assumeInserter.insertAssumeInstructions(code, timing);
      previous = printMethod(code, "IR after inserting assume instructions (SSA)", previous);
    }

    // Must run after assume insertion.
    CheckNotNullConverter.runIfNecessary(appView, code);
    previous = printMethod(code, "IR after check not null converter (SSA)", previous);

    if (inliner != null && !isDebugMode) {
      timing.begin("Inlining");
      inliner.performInlining(code.context(), code, feedback, methodProcessor, timing);
      timing.end();
      assert code.verifyTypes(appView);
      previous = printMethod(code, "IR after inlining (SSA)", previous);
      timing.begin("Propagate member values");
      memberValuePropagation.run(code);
      timing.end();
      previous = printMethod(code, "IR after member-value propagation (SSA)", previous);
    }

    if (appView.appInfo().hasLiveness()) {
      // Reflection optimization 1. getClass() / forName() -> const-class
      timing.begin("Rewrite to const class");
      ReflectionOptimizer.rewriteGetClassOrForNameToConstClass(appView.withLiveness(), code);
      timing.end();
    }

    if (!isDebugMode) {
      new ClassGetNameOptimizer(appView)
          .run(code, methodProcessor, methodProcessingContext, timing);
      timing.begin("Optimize library methods");
      appView
          .libraryMethodOptimizer()
          .optimize(code, feedback, methodProcessor, methodProcessingContext);
      timing.end();
      code.removeRedundantBlocks();
      assert code.isConsistentSSA(appView);
      previous = printMethod(code, "IR after class library method optimizer (SSA)", previous);
    }

    assert code.verifyTypes(appView);

    if (devirtualizer != null) {
      assert code.verifyTypes(appView);
      devirtualizer.run(code, methodProcessor, methodProcessingContext, timing);
      previous = printMethod(code, "IR after devirtualizer (SSA)", previous);
    }

    assert code.verifyTypes(appView);

    if (appView.options().desugarState.isOn()
        && (methodProcessor.isPrimaryMethodProcessor() || methodProcessor.isD8MethodProcessor())) {
      timing.begin("Rewrite AssertionError");
      new AssertionErrorTwoArgsConstructorRewriter(appView)
          .rewrite(code, methodProcessor, methodProcessingContext);
      timing.end();
    }

    rewriterPassCollection.run(
        code, methodProcessor, methodProcessingContext, timing, previous, options);

    if (typeSwitchIRRewriter != null) {
      typeSwitchIRRewriter.run(code);
    }

    timing.begin("Optimize class initializers");
    ClassInitializerDefaultsResult classInitializerDefaultsResult =
        classInitializerDefaultsOptimization.optimize(code, feedback);
    timing.end();
    previous = printMethod(code, "IR after class initializer optimisation (SSA)", previous);

    // Dead code removal. Performed after simplifications to remove code that becomes dead
    // as a result of those simplifications. The following optimizations could reveal more
    // dead code which is removed right before register allocation in performRegisterAllocation.
    deadCodeRemover.run(code, timing);
    assert code.isConsistentSSA(appView);
    previous = printMethod(code, "IR after dead code removal (SSA)", previous);

    if (options.testing.invertConditionals) {
      invertConditionalsForTesting(code);
      previous = printMethod(code, "IR after inverting conditionals for testing (SSA)", previous);
    }

    assert code.verifyTypes(appView);

    if (classInliner != null) {
      timing.begin("Inline classes");
      // Class inliner should work before lambda merger, so if it inlines the
      // lambda, it does not get collected by merger.
      classInliner.processMethodCode(
          context, code, feedback, methodProcessor, methodProcessingContext, timing);
      timing.end();
      code.removeRedundantBlocks();
      assert code.isConsistentSSA(appView);
      assert code.verifyTypes(appView);
      previous = printMethod(code, "IR after class inlining (SSA)", previous);
    }

    if (!code.getConversionOptions().isGeneratingLir()) {
      new FilledNewArrayRewriter(appView)
          .run(code, methodProcessor, methodProcessingContext, timing);
      previous = printMethod(code, "IR after filled-new-array rewriter (SSA)", previous);
    }

    // Remove string switches prior to canonicalization to ensure that the constants that are
    // being introduced will be canonicalized if possible.
    new StringSwitchRemover(appView, identifierNameStringMarker)
        .run(code, methodProcessor, methodProcessingContext, timing);
    previous = printMethod(code, "IR after StringSwitchRemover (SSA)", previous);
    if (!options.getTestingOptions().isSupportedLirPhase()
        && options.enableStringConcatInstruction) {
      new StringConcatRemover(appView).run(code, timing);
      previous = printMethod(code, "IR after StringConcatRemover (SSA)", previous);
    }

    // TODO(mkroghj) Test if shorten live ranges is worth it.
    if (options.isGeneratingDex()) {
      timing.begin("Canonicalize constants");
      ConstantCanonicalizer constantCanonicalizer =
          new ConstantCanonicalizer(appView, context, code);
      constantCanonicalizer.canonicalize();
      timing.end();
      previous = printMethod(code, "IR after constant canonicalization (SSA)", previous);
      if (methodConversionOptions.isGeneratingDex()) {
        new DexConstantOptimizer(appView, constantCanonicalizer)
            .run(code, methodProcessor, methodProcessingContext, timing);
        previous = printMethod(code, "IR after DEX constant optimization (SSA)", previous);
      }
    }

    if (removeVerificationErrorForUnknownReturnedValues != null) {
      removeVerificationErrorForUnknownReturnedValues.run(context, code, timing);
    }

    timing.begin("Canonicalize idempotent calls");
    idempotentFunctionCallCanonicalizer.canonicalize(code);
    timing.end();
    previous =
        printMethod(code, "IR after idempotent function call canonicalization (SSA)", previous);

    assert code.verifyTypes(appView);

    deadCodeRemover.run(code, timing);

    new ParentConstructorHoistingCodeRewriter(appView)
        .run(code, methodProcessor, methodProcessingContext, timing);
    if (appView.hasClassHierarchy()) {
      new UnusedComposableArgumentSimplifier(appView.withClassHierarchy())
          .run(code, methodProcessor, methodProcessingContext, timing);
    }

    BytecodeMetadataProvider.Builder bytecodeMetadataProviderBuilder =
        BytecodeMetadataProvider.builder();
    if (appView.enableWholeProgramOptimizations()) {
      timing.begin("Collect optimization info");
      collectOptimizationInfo(
          context,
          code,
          classInitializerDefaultsResult,
          feedback,
          methodProcessor,
          bytecodeMetadataProviderBuilder,
          timing);
      timing.end();
    }

    timing.begin("Redundant catch/rethrow elimination");
    new ThrowCatchOptimizer(appView).optimizeRedundantCatchRethrowInstructions(code);
    timing.end();
    previous = printMethod(code, "IR after redundant catch/rethrow elimination (SSA)", previous);

    if (assumeInserter != null) {
      timing.begin("Remove assume instructions");
      new AssumeRemover(appView, true).run(code, methodProcessor, methodProcessingContext, timing);
      timing.end();
      previous = printMethod(code, "IR after removing assume instructions (SSA)", previous);

      // TODO(b/214496607): Remove when dynamic types are safe w.r.t. interface assignment rules.
      new MoveResultRewriter(appView).run(code, methodProcessor, methodProcessingContext, timing);
      previous = printMethod(code, "IR after move result rewriter (SSA)", previous);
    }

    // Assert that we do not have unremoved non-sense code in the output, e.g., v <- non-null NULL.
    assert code.verifyNoNullabilityBottomTypes();
    assert code.verifyTypes(appView);

    appView.withD8BottomUpOutliner(outliner -> outliner.scan(code));

    previous = printMethod(code, "Optimized IR (SSA)", previous);
    timing.begin("Finalize IR");
    finalizeIR(code, feedback, bytecodeMetadataProviderBuilder.build(), timing, previous);
    timing.end();
    maybeMarkCallersForProcessing(context, methodProcessor);
    return timing;
  }

  private boolean shouldPassThrough(ProgramMethod method) {
    if (appView.isCfByteCodePassThrough(method)) {
      return true;
    }
    Code code = method.getDefinition().getCode();
    assert !code.isThrowNullCode();
    if (code.isDefaultInstanceInitializerCode()) {
      // Passthrough unless the parent constructor may be inlineable.
      if (options.canInitNewInstanceUsingSuperclassConstructor()) {
        DexMethod parentConstructorReference =
            DefaultInstanceInitializerCode.getParentConstructor(method, appView.dexItemFactory());
        DexClassAndMethod parentConstructor = appView.definitionFor(parentConstructorReference);
        if (parentConstructor != null && parentConstructor.isProgramMethod()) {
          return false;
        }
      }
      return true;
    }
    return false;
  }

  // Compute optimization info summary for the current method unless it is pinned
  // (in that case we should not be making any assumptions about the behavior of the method).
  public void collectOptimizationInfo(
      ProgramMethod method,
      IRCode code,
      ClassInitializerDefaultsResult classInitializerDefaultsResult,
      OptimizationFeedback feedback,
      MethodProcessor methodProcessor,
      BytecodeMetadataProvider.Builder bytecodeMetadataProviderBuilder,
      Timing timing) {

    reprocessingOptimizationCollection.irAnalysis(method, code, methodProcessor, timing);

    if (inliner != null) {
      inliner.recordCallEdgesForMultiCallerInlining(method, code, methodProcessor, timing);
    }

    if (libraryMethodOverrideAnalysis != null) {
      timing.begin("Analyze library method overrides");
      libraryMethodOverrideAnalysis.analyze(code);
      timing.end();
    }

    if (fieldAccessAnalysis != null) {
      timing.begin("Analyze field accesses");
      fieldAccessAnalysis.recordFieldAccesses(
          code, bytecodeMetadataProviderBuilder, feedback, methodProcessor);
      if (classInitializerDefaultsResult != null) {
        fieldAccessAnalysis.acceptClassInitializerDefaultsResult(classInitializerDefaultsResult);
      }
      timing.end();
    }

    if (options.debug || appView.getKeepInfo(code.context()).isCodeReplacementAllowed(options)) {
      return;
    }

    InstanceFieldInitializationInfoCollection instanceFieldInitializationInfos = null;
    StaticFieldValues staticFieldValues = null;
    if (method.getDefinition().isInitializer()) {
      if (method.getDefinition().isClassInitializer()) {
        staticFieldValues =
            StaticFieldValueAnalysis.run(
                appView, code, classInitializerDefaultsResult, feedback, methodProcessor, timing);
        reprocessingOptimizationCollection.classInitializerAnalysis(method, staticFieldValues);
      } else {
        instanceFieldInitializationInfos =
            InstanceFieldValueAnalysis.run(
                appView, code, classInitializerDefaultsResult, feedback, timing);
      }
    }
    if (typeSwitchIRRewriter != null) {
      typeSwitchIRRewriter.recordEnumState(method.getHolder(), staticFieldValues);
    }
    if (appView.options().protoShrinking().enableRemoveProtoEnumSwitchMap()) {
      appView
          .protoShrinker()
          .protoEnumSwitchMapRemover
          .recordStaticValues(method.getHolder(), staticFieldValues);
    }
    methodOptimizationInfoCollector.collectMethodOptimizationInfo(
        method,
        code,
        feedback,
        dynamicTypeOptimization,
        instanceFieldInitializationInfos,
        methodProcessor,
        timing);
  }

  public void removeDeadCodeAndFinalizeIR(
      IRCode code, OptimizationFeedback feedback, Timing timing) {
    if (!code.getConversionOptions().isGeneratingLir()) {
      new FilledNewArrayRewriter(appView).run(code, timing);
      new StringSwitchRemover(appView, identifierNameStringMarker).run(code, timing);
      if (appView.options().enableStringConcatInstruction) {
        new StringConcatRemover(appView).run(code, timing);
      }
    }
    code.removeRedundantBlocks();
    deadCodeRemover.run(code, timing);
    finalizeIR(code, feedback, BytecodeMetadataProvider.empty(), timing, "");
  }

  public void finalizeIR(
      IRCode code,
      OptimizationFeedback feedback,
      BytecodeMetadataProvider bytecodeMetadataProvider,
      Timing timing,
      String printString) {
    if (code.getConversionOptions().isBranchSimplificationRequired()
        && !code.getConversionOptions().hasSeenBranchSimplification()) {
      return;
    }
    if (options.testing.roundtripThroughLir) {
      code = roundtripThroughLir(code, bytecodeMetadataProvider, timing);
    }
    ProgramMethod method = code.context();
    IRFinalizer<?> finalizer = code.getConversionOptions().getFinalizer(deadCodeRemover, appView);
    method.setCode(
        finalizer.finalizeCode(code, bytecodeMetadataProvider, timing, printString), appView);
    markProcessed(code, feedback);
    printMethod(code.context(), "After finalization");
  }

  private void maybeMarkCallersForProcessing(
      ProgramMethod method, MethodProcessor methodProcessor) {
    if (methodProcessor.isPostMethodProcessor()) {
      PostMethodProcessor postMethodProcessor = methodProcessor.asPostMethodProcessor();
      if (shouldMarkCallersForProcessing(method)) {
        postMethodProcessor.markCallersForProcessing(method);
      }
    }
  }

  private boolean shouldMarkCallersForProcessing(ProgramMethod method) {
    Code bytecode = method.getDefinition().getCode();
    InlinerOptions inlinerOptions = appView.options().inlinerOptions();
    int instructionLimit = inlinerOptions.getSimpleInliningInstructionLimit();
    int estimatedIncrement = getEstimatedInliningInstructionLimitIncrementForReturn();
    if (bytecode.estimatedSizeForInliningAtMost(instructionLimit + estimatedIncrement)) {
      return true;
    }
    if (delayedOptimizationFeedback.hasPendingOptimizationInfo(method)) {
      MethodOptimizationInfo oldOptimizationInfo = method.getOptimizationInfo();
      MethodOptimizationInfo newOptimizationInfo =
          delayedOptimizationFeedback.getMethodOptimizationInfoForUpdating(method);
      if (!oldOptimizationInfo
          .getAbstractReturnValue()
          .equals(newOptimizationInfo.getAbstractReturnValue())) {
        return true;
      }
      if (!oldOptimizationInfo.getDynamicType().equals(newOptimizationInfo.getDynamicType())) {
        return true;
      }
      if (oldOptimizationInfo.mayHaveSideEffects() && !newOptimizationInfo.mayHaveSideEffects()) {
        return true;
      }
      if (!oldOptimizationInfo.neverReturnsNormally()
          && newOptimizationInfo.neverReturnsNormally()) {
        return true;
      }
      if (!oldOptimizationInfo.returnsArgument() && newOptimizationInfo.returnsArgument()) {
        return true;
      }
    }
    return false;
  }

  private int getEstimatedInliningInstructionLimitIncrementForReturn() {
    return 1;
  }

  private IRCode roundtripThroughLir(
      IRCode code, BytecodeMetadataProvider bytecodeMetadataProvider, Timing timing) {
    IRCode round1 =
        doRoundtripWithStrategy(code, new ExternalPhisStrategy(), "indirect phis", timing);
    IRCode round2 =
        doRoundtripWithStrategy(round1, new PhiInInstructionsStrategy(), "inline phis", timing);
    remapBytecodeMetadataProvider(code, round2, bytecodeMetadataProvider);
    return round2;
  }

  private static void remapBytecodeMetadataProvider(
      IRCode oldCode, IRCode newCode, BytecodeMetadataProvider bytecodeMetadataProvider) {
    InstructionIterator it1 = oldCode.instructionIterator();
    InstructionIterator it2 = newCode.instructionIterator();
    while (it1.hasNext() && it2.hasNext()) {
      bytecodeMetadataProvider.remap(it1.next(), it2.next());
    }
    assert !it1.hasNext() && !it2.hasNext();
  }

  private <EV, S extends LirStrategy<Value, EV>> IRCode doRoundtripWithStrategy(
      IRCode code, S strategy, String name, Timing timing) {
    timing.begin(name, n -> "IR->LIR (" + n + ")");
    LirCode<EV> lirCode =
        IR2LirConverter.translate(
            code,
            BytecodeMetadataProvider.empty(),
            strategy.getEncodingStrategy(),
            appView.options());
    timing.end();
    // Check that printing does not fail.
    String lirString = lirCode.toString();
    assert !lirString.isEmpty();
    timing.begin(name, n -> "LIR->IR (" + n + ")");
    IRCode irCode =
        Lir2IRConverter.translate(
            code.context(),
            lirCode,
            strategy.getDecodingStrategy(lirCode, new NumberGenerator()),
            appView,
            null,
            RewrittenPrototypeDescription.none(),
            (MutableMethodConversionOptions) code.getConversionOptions());
    timing.end();
    return irCode;
  }

  public void markProcessed(IRCode code, OptimizationFeedback feedback) {
    // After all the optimizations have take place, we compute whether method should be inlined.
    ConstraintWithTarget state =
        inliner != null ? inliner.computeInliningConstraint(code) : ConstraintWithTarget.NEVER;
    feedback.markProcessed(code.context().getDefinition(), state);
  }

  public void printPhase(String phase) {
    if (!options.extensiveLoggingFilter.isEmpty()) {
      System.out.println("Entering phase: " + phase);
    }
  }

  public String printMethod(IRCode code, String title, String previous) {
    return printMethodIR(code, title, previous, options);
  }

  public static String printMethodIR(
      IRCode code, String title, String previous, InternalOptions options) {
    if (options.extensiveLoggingFilter.isEmpty()) {
      return previous;
    }
    String methodString = code.method().getReference().toSourceString();
    if (options.extensiveLoggingFilter.contains(methodString)) {
      String current = code.toString();
      System.out.println();
      System.out.println("-----------------------------------------------------------------------");
      System.out.println(title);
      System.out.println("-----------------------------------------------------------------------");
      if (previous != null && previous.equals(current)) {
        System.out.println("Unchanged");
      } else {
        System.out.println(current);
      }
      System.out.println("-----------------------------------------------------------------------");
      return current;
    }
    return previous;
  }

  public void printMethod(ProgramMethod method, String title) {
    printMethod(method, title, options);
  }

  public static void printMethod(ProgramMethod method, String title, InternalOptions options) {
    if (!options.extensiveLoggingFilter.isEmpty()
        && options.extensiveLoggingFilter.contains(method.getReference().toSourceString())) {
      String current = method.getDefinition().codeToString();
      System.out.println();
      System.out.println("-----------------------------------------------------------------------");
      System.out.println(title);
      System.out.println("-----------------------------------------------------------------------");
      System.out.println(current);
      System.out.println("-----------------------------------------------------------------------");
    }
  }

  public void onMethodFullyInlined(ProgramMethod method, ProgramMethod singleCaller) {
    internalOnMethodPruned(method);
    prunedItemsBuilder.addFullyInlinedMethod(method.getReference(), singleCaller);
  }

  /**
   * Called when a method is pruned as a result of optimizations during IR processing in R8, to
   * allow optimizations that track sets of methods to fixup their state.
   */
  public void onMethodPruned(ProgramMethod method) {
    internalOnMethodPruned(method);
    prunedItemsBuilder.addRemovedMethod(method.getReference());
  }

  private void internalOnMethodPruned(ProgramMethod method) {
    assert appView.enableWholeProgramOptimizations();
    assert method.getHolder().lookupMethod(method.getReference()) == null;
    reprocessingOptimizationCollection.onMethodPruned(method);
    if (fieldAccessAnalysis != null) {
      fieldAccessAnalysis.fieldAssignmentTracker().onMethodPruned(method);
    }
    if (inliner != null) {
      inliner.onMethodPruned(method);
    }
  }

  /**
   * Called when a method is transformed into an abstract or "throw null" method as a result of
   * optimizations during IR processing in R8.
   */
  public void onMethodCodePruned(ProgramMethod method) {
    assert appView.enableWholeProgramOptimizations();
    assert method.getHolder().lookupMethod(method.getReference()) != null;
    reprocessingOptimizationCollection.onMethodCodePruned(method);
    if (fieldAccessAnalysis != null) {
      fieldAccessAnalysis.fieldAssignmentTracker().onMethodCodePruned(method);
    }
    if (inliner != null) {
      inliner.onMethodCodePruned(method);
    }
  }
}
