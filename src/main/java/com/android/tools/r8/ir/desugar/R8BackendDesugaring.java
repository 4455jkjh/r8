// Copyright (c) 2025, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.desugar;

import com.android.tools.r8.contexts.CompilationContext.MethodProcessingContext;
import com.android.tools.r8.contexts.CompilationContext.ProcessorContext;
import com.android.tools.r8.graph.AppInfoWithClassHierarchy;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.Code;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.graph.bytecodemetadata.BytecodeMetadataProvider;
import com.android.tools.r8.ir.code.IRCode;
import com.android.tools.r8.ir.conversion.LensCodeRewriterUtils;
import com.android.tools.r8.ir.conversion.LirConverter;
import com.android.tools.r8.ir.conversion.MethodConversionOptions;
import com.android.tools.r8.ir.conversion.finalizer.IRFinalizer;
import com.android.tools.r8.ir.desugar.apimodel.ApiInvokeOutlinerDesugaring;
import com.android.tools.r8.ir.desugar.apimodel.LirToLirApiInvokeOutlinerDesugaring;
import com.android.tools.r8.ir.desugar.desugaredlibrary.R8LibraryDesugaringGraphLens;
import com.android.tools.r8.ir.desugar.desugaredlibrary.apiconversion.DesugaredLibraryAPIConverter;
import com.android.tools.r8.ir.desugar.desugaredlibrary.apiconversion.LirToLirDesugaredLibraryApiConverter;
import com.android.tools.r8.ir.desugar.desugaredlibrary.disabledesugarer.DesugaredLibraryDisableDesugarer;
import com.android.tools.r8.ir.desugar.desugaredlibrary.disabledesugarer.LirToLirDesugaredLibraryDisableDesugarer;
import com.android.tools.r8.ir.desugar.desugaredlibrary.retargeter.DesugaredLibraryLibRewriter;
import com.android.tools.r8.ir.desugar.desugaredlibrary.retargeter.LirToLirDesugaredLibraryLibRewriter;
import com.android.tools.r8.ir.desugar.desugaredlibrary.retargeter.LirToLirDesugaredLibraryRetargeter;
import com.android.tools.r8.ir.desugar.itf.InterfaceMethodProcessorFacade;
import com.android.tools.r8.ir.desugar.itf.InterfaceMethodRewriter;
import com.android.tools.r8.ir.desugar.itf.LirToLirInterfaceMethodRewriter;
import com.android.tools.r8.ir.optimize.DeadCodeRemover;
import com.android.tools.r8.profile.rewriting.ProfileCollectionAdditions;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.ThreadUtils;
import com.android.tools.r8.utils.collections.ProgramMethodSet;
import com.android.tools.r8.utils.collections.ProgramMethodSet.ConcurrentProgramMethodSet;
import com.android.tools.r8.utils.timing.Timing;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;

public class R8BackendDesugaring {

  private final AppView<? extends AppInfoWithClassHierarchy> appView;
  private final InternalOptions options;

  public R8BackendDesugaring(AppView<? extends AppInfoWithClassHierarchy> appView) {
    this.appView = appView;
    this.options = appView.options();
  }

  public static void runIfNecessary(
      AppView<? extends AppInfoWithClassHierarchy> appView,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    if (needsApiModeling(appView) || needsLibraryDesugaring(appView)) {
      assert appView.options().isGeneratingDex();
      new R8BackendDesugaring(appView).run(executorService, timing);
    }
  }

  private static boolean needsApiModeling(AppView<?> appView) {
    InternalOptions options = appView.options();
    return options.apiModelingOptions().isApiModelingEnabled()
        && options.apiModelingOptions().isLirToLirApiOutliningEnabled(appView);
  }

  private static boolean needsLibraryDesugaring(AppView<?> appView) {
    InternalOptions options = appView.options();
    if (options.isDesugaring() && options.getLibraryDesugaringOptions().isEnabled()) {
      assert options.getLibraryDesugaringOptions().isLirToLirLibraryDesugaringEnabled(appView);
      return true;
    }
    return false;
  }

  private void run(ExecutorService executorService, Timing timing) throws ExecutionException {
    // Bring the LIR up-to-date.
    LirConverter.rewriteLirWithLens(appView, timing, executorService);

    // In R8 partial, commit the D8 classes to the app so that they will also be subject to library
    // desugaring.
    partialSubCompilationSetup(timing);

    // Apply library desugaring.
    ProfileCollectionAdditions profileCollectionAdditions =
        ProfileCollectionAdditions.create(appView);
    ConcurrentProgramMethodSet synthesizedMethods = ProgramMethodSet.createConcurrent();
    runInstructionDesugaring(
        profileCollectionAdditions, synthesizedMethods, executorService, timing);
    if (needsLibraryDesugaring(appView)) {
      runPostProcessingDesugaring(
          profileCollectionAdditions, synthesizedMethods, executorService, timing);
    }

    // Commit profile updates and convert synthesized methods to DEX.
    profileCollectionAdditions.commit(appView, timing);
    processSynthesizedMethods(synthesizedMethods, executorService, timing);

    // Commit pending synthetics.
    timing.time("Commit pending synthetics", () -> appView.rebuildAppInfo(timing));

    // In R8 partial, uncommit the D8 classes from the app so that they will not be subject to whole
    // program optimizations.
    partialSubCompilationTearDown(timing);

    assert !appView.getSyntheticItems().hasPendingSyntheticClasses();
  }

  private void runInstructionDesugaring(
      ProfileCollectionAdditions profileCollectionAdditions,
      ConcurrentProgramMethodSet synthesizedMethods,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    timing.begin("Lir-to-lir desugaring");
    timing.begin("Prelude");
    CfInstructionDesugaringEventConsumer eventConsumer =
        CfInstructionDesugaringEventConsumer.createForR8LibraryDesugaring(
            appView, profileCollectionAdditions, synthesizedMethods);
    LirToLirApiInvokeOutlinerDesugaring apiOutliner =
        needsApiModeling(appView)
            ? ApiInvokeOutlinerDesugaring.createLirToLir(
                appView, appView.apiLevelCompute(), eventConsumer)
            : null;
    LirToLirDesugaredLibraryDisableDesugarer desugaredLibraryDisableDesugarer = null;
    LirToLirDesugaredLibraryLibRewriter desugaredLibraryLibRewriter = null;
    LirToLirDesugaredLibraryRetargeter desugaredLibraryRetargeter = null;
    LirToLirInterfaceMethodRewriter interfaceMethodRewriter = null;
    LirToLirDesugaredLibraryApiConverter desugaredLibraryApiConverter = null;
    if (needsLibraryDesugaring(appView)) {
      desugaredLibraryDisableDesugarer = DesugaredLibraryDisableDesugarer.createLirToLir(appView);
      desugaredLibraryLibRewriter =
          DesugaredLibraryLibRewriter.createLirToLir(appView, eventConsumer);
      desugaredLibraryRetargeter =
          LirToLirDesugaredLibraryRetargeter.createLirToLir(appView, eventConsumer);
      interfaceMethodRewriter = InterfaceMethodRewriter.createLirToLir(appView, eventConsumer);
      desugaredLibraryApiConverter =
          DesugaredLibraryAPIConverter.createForLirToLir(
              appView, eventConsumer, interfaceMethodRewriter);
    }
    ProcessorContext processorContext = appView.createProcessorContext();
    timing.end();

    runInstructionDesugaringOnClasses(
        apiOutliner,
        desugaredLibraryDisableDesugarer,
        desugaredLibraryLibRewriter,
        desugaredLibraryRetargeter,
        interfaceMethodRewriter,
        desugaredLibraryApiConverter,
        eventConsumer,
        processorContext,
        executorService,
        timing);

    // Move the pending methods and mark them live and ready for tracing.
    timing.begin("Postlude");
    List<ProgramMethod> needsProcessing = eventConsumer.finalizeDesugaring();
    assert needsProcessing.isEmpty();

    if (desugaredLibraryApiConverter != null) {
      desugaredLibraryApiConverter.generateTrackingWarnings();
    }

    // Commit pending synthetics.
    appView.rebuildAppInfo(timing);
    assert !appView.getSyntheticItems().hasPendingSyntheticClasses();
    timing.end().end();
  }

  private void runInstructionDesugaringOnClasses(
      LirToLirApiInvokeOutlinerDesugaring apiOutliner,
      LirToLirDesugaredLibraryDisableDesugarer desugaredLibraryDisableDesugarer,
      LirToLirDesugaredLibraryLibRewriter desugaredLibraryLibRewriter,
      LirToLirDesugaredLibraryRetargeter desugaredLibraryRetargeter,
      LirToLirInterfaceMethodRewriter interfaceMethodRewriter,
      LirToLirDesugaredLibraryApiConverter desugaredLibraryApiConverter,
      CfInstructionDesugaringEventConsumer eventConsumer,
      ProcessorContext processorContext,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    ThreadUtils.processItems(
        appView.appInfo().classes(),
        clazz -> {
          Timing threadTiming =
              timing.createThreadTiming(clazz, c -> "Desugar " + c.getTypeName(), options);
          runInstructionDesugaringOnClass(
              clazz,
              apiOutliner,
              desugaredLibraryDisableDesugarer,
              desugaredLibraryLibRewriter,
              desugaredLibraryRetargeter,
              interfaceMethodRewriter,
              desugaredLibraryApiConverter,
              eventConsumer,
              processorContext,
              threadTiming);
          threadTiming.end().notifyThreadTimingFinished();
        },
        options.getThreadingModule(),
        executorService);
    appView.getTypeElementFactory().clearTypeElementsCache();
  }

  private void runInstructionDesugaringOnClass(
      DexProgramClass clazz,
      LirToLirApiInvokeOutlinerDesugaring apiOutliner,
      LirToLirDesugaredLibraryDisableDesugarer desugaredLibraryDisableDesugarer,
      LirToLirDesugaredLibraryLibRewriter desugaredLibraryLibRewriter,
      LirToLirDesugaredLibraryRetargeter desugaredLibraryRetargeter,
      LirToLirInterfaceMethodRewriter interfaceMethodRewriter,
      LirToLirDesugaredLibraryApiConverter desugaredLibraryApiConverter,
      CfInstructionDesugaringEventConsumer eventConsumer,
      ProcessorContext processorContext,
      Timing timing) {
    clazz.forEachProgramMethodMatching(
        method -> method.hasCode() && method.getCode().isLirCode(),
        method -> {
          MethodProcessingContext methodProcessingContext =
              processorContext.createMethodProcessingContext(method);
          R8LibraryDesugaringGraphLens libraryDesugaringGraphLens =
              new R8LibraryDesugaringGraphLens(
                  appView,
                  apiOutliner,
                  desugaredLibraryApiConverter,
                  desugaredLibraryDisableDesugarer,
                  desugaredLibraryLibRewriter,
                  desugaredLibraryRetargeter,
                  interfaceMethodRewriter,
                  eventConsumer,
                  method,
                  methodProcessingContext);
          LirConverter.rewriteLirMethodWithLens(
              method, appView, libraryDesugaringGraphLens, LensCodeRewriterUtils.empty(), timing);
        });
  }

  private void runPostProcessingDesugaring(
      ProfileCollectionAdditions profileCollectionAdditions,
      ConcurrentProgramMethodSet synthesizedMethods,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    try (Timing t0 = timing.begin("Post processing desugaring")) {
      CfPostProcessingDesugaringEventConsumer eventConsumer =
          CfPostProcessingDesugaringEventConsumer.createForR8LirToLirLibraryDesugaring(
              appView, profileCollectionAdditions, synthesizedMethods);
      InterfaceMethodProcessorFacade interfaceDesugaring =
          InterfaceMethodProcessorFacade.createForR8LirToLirLibraryDesugaring(appView);
      CfPostProcessingDesugaringCollection.createForR8LirToLirLibraryDesugaring(
              appView, interfaceDesugaring)
          .postProcessingDesugaring(
              appView.appInfo().classes(), eventConsumer, executorService, timing);
    }
  }

  private void processSynthesizedMethods(
      ProgramMethodSet synthesizedMethods, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    timing.begin("Process synthesized methods");
    ThreadUtils.processItems(
        synthesizedMethods,
        method -> {
          IRCode code = method.buildIR(appView, MethodConversionOptions.forLirPhase(appView));
          DeadCodeRemover deadCodeRemover = new DeadCodeRemover(appView);
          IRFinalizer<?> finalizer =
              code.getConversionOptions().getFinalizer(deadCodeRemover, appView);
          Code lirCode =
              finalizer.finalizeCode(code, BytecodeMetadataProvider.empty(), Timing.empty());
          method.setCode(lirCode, appView);
        },
        options.getThreadingModule(),
        executorService);
    timing.end();
  }

  private void partialSubCompilationSetup(Timing timing) {
    if (options.partialSubCompilationConfiguration != null) {
      timing.begin("Partial sub compilation setup");
      options.partialSubCompilationConfiguration.asR8().commitDexingOutputClasses(appView);
      timing.end();
    }
  }

  private void partialSubCompilationTearDown(Timing timing) {
    if (options.partialSubCompilationConfiguration != null) {
      timing.begin("Partial sub compilation tear down");
      options.partialSubCompilationConfiguration.asR8().uncommitDexingOutputClasses(appView);
      timing.end();
    }
  }
}
