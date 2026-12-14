// Copyright (c) 2016, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.utils;

import static com.android.tools.r8.utils.AndroidApiLevel.B;
import static com.android.tools.r8.utils.SystemPropertyUtils.isSystemPropertySet;
import static com.android.tools.r8.utils.SystemPropertyUtils.parseSystemPropertyForDevelopmentOrDefault;
import static com.android.tools.r8.utils.SystemPropertyUtils.parseSystemPropertyOrDefault;

import com.android.tools.r8.AndroidResourceConsumer;
import com.android.tools.r8.AndroidResourceProvider;
import com.android.tools.r8.CancelCompilationChecker;
import com.android.tools.r8.ClassFileConsumer;
import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.DataResourceConsumer;
import com.android.tools.r8.DesugarGraphConsumer;
import com.android.tools.r8.DexFilePerClassFileConsumer;
import com.android.tools.r8.DexIndexedConsumer;
import com.android.tools.r8.FeatureSplit;
import com.android.tools.r8.GlobalSyntheticsConsumer;
import com.android.tools.r8.MapIdProvider;
import com.android.tools.r8.ProgramConsumer;
import com.android.tools.r8.ResourceShrinkerConfiguration;
import com.android.tools.r8.SourceFileProvider;
import com.android.tools.r8.StringConsumer;
import com.android.tools.r8.SyntheticInfoConsumer;
import com.android.tools.r8.Version;
import com.android.tools.r8.androidapi.AndroidApiModelingOptions;
import com.android.tools.r8.assistant.AssistantOptions;
import com.android.tools.r8.cf.CfVersion;
import com.android.tools.r8.classmerging.Policy;
import com.android.tools.r8.debuginfo.DebugRepresentation;
import com.android.tools.r8.dex.ApplicationReader.ProgramClassConflictResolver;
import com.android.tools.r8.dex.Constants;
import com.android.tools.r8.dex.IndexedItemCollection;
import com.android.tools.r8.dex.Marker;
import com.android.tools.r8.dex.Marker.Backend;
import com.android.tools.r8.dex.Marker.Tool;
import com.android.tools.r8.dex.MixedSectionLayoutStrategy;
import com.android.tools.r8.dex.VirtualFile;
import com.android.tools.r8.dump.DumpOptions;
import com.android.tools.r8.errors.CompilationError;
import com.android.tools.r8.errors.DuplicateTypeInProgramAndLibraryDiagnostic;
import com.android.tools.r8.errors.IncompleteNestNestDesugarDiagnosic;
import com.android.tools.r8.errors.InterfaceDesugarMissingTypeDiagnostic;
import com.android.tools.r8.errors.InvalidDebugInfoException;
import com.android.tools.r8.errors.InvalidLibrarySuperclassDiagnostic;
import com.android.tools.r8.errors.MissingNestHostNestDesugarDiagnostic;
import com.android.tools.r8.experimental.graphinfo.GraphConsumer;
import com.android.tools.r8.features.FeatureSplitConfiguration;
import com.android.tools.r8.graph.AppInfoWithClassHierarchy;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.AppView.WholeProgramOptimizations;
import com.android.tools.r8.graph.DexClass;
import com.android.tools.r8.graph.DexClassAndMethod;
import com.android.tools.r8.graph.DexClasspathClass;
import com.android.tools.r8.graph.DexDefinitionSupplier;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexItem;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.graph.DexLibraryClass;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexReference;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.graph.classmerging.MergedClassesProvenance;
import com.android.tools.r8.horizontalclassmerging.HorizontallyMergedClasses;
import com.android.tools.r8.inspector.internal.InspectorImpl;
import com.android.tools.r8.ir.analysis.proto.ProtoReferences;
import com.android.tools.r8.ir.analysis.type.TypeElement;
import com.android.tools.r8.ir.code.IRCode;
import com.android.tools.r8.ir.desugar.desugaredlibrary.LibraryDesugaringOptions;
import com.android.tools.r8.ir.desugar.nest.Nest;
import com.android.tools.r8.ir.optimize.Inliner;
import com.android.tools.r8.ir.optimize.enums.EnumDataMap;
import com.android.tools.r8.ir.optimize.numberunboxer.NumberUnboxerOptions;
import com.android.tools.r8.ir.optimize.outliner.bottomup.BottomUpOutlinerOptions;
import com.android.tools.r8.keepradius.KeepRadiusOptions;
import com.android.tools.r8.metadata.D8BuildMetadata;
import com.android.tools.r8.metadata.R8BuildMetadata;
import com.android.tools.r8.naming.ClassNameMapper;
import com.android.tools.r8.naming.InternalMapConsumer;
import com.android.tools.r8.naming.MapVersion;
import com.android.tools.r8.naming.NamingLens;
import com.android.tools.r8.naming.mappinginformation.MergedClassesInformation;
import com.android.tools.r8.optimize.accessmodification.AccessModifierOptions;
import com.android.tools.r8.optimize.argumentpropagation.ArgumentPropagatorEventConsumer;
import com.android.tools.r8.optimize.compose.ComposeOptions;
import com.android.tools.r8.optimize.redundantbridgeremoval.RedundantBridgeRemovalOptions;
import com.android.tools.r8.optimize.singlecaller.SingleCallerInlinerOptions;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.partial.R8PartialCompilationConfiguration;
import com.android.tools.r8.partial.R8PartialSubCompilationConfiguration;
import com.android.tools.r8.partial.R8PartialSubCompilationConfiguration.R8PartialD8SubCompilationConfiguration;
import com.android.tools.r8.partial.R8PartialSubCompilationConfiguration.R8PartialR8SubCompilationConfiguration;
import com.android.tools.r8.position.Position;
import com.android.tools.r8.profile.art.ArtProfileOptions;
import com.android.tools.r8.profile.startup.StartupOptions;
import com.android.tools.r8.profile.startup.instrumentation.InstrumentationOptions;
import com.android.tools.r8.references.ClassReference;
import com.android.tools.r8.references.Reference;
import com.android.tools.r8.repackaging.RepackagingLens;
import com.android.tools.r8.shaking.AppInfoWithLiveness;
import com.android.tools.r8.shaking.Enqueuer.Mode;
import com.android.tools.r8.shaking.GlobalKeepInfoConfiguration;
import com.android.tools.r8.shaking.KeepSpecificationSource;
import com.android.tools.r8.shaking.ProguardConfiguration;
import com.android.tools.r8.shaking.ProguardConfigurationRule;
import com.android.tools.r8.synthesis.SyntheticItemsOptions;
import com.android.tools.r8.synthesis.SyntheticNaming.SyntheticKind;
import com.android.tools.r8.threading.ThreadingModule;
import com.android.tools.r8.threading.ThreadingModuleLoader;
import com.android.tools.r8.tracereferences.TraceReferencesNativeReferencesConsumer;
import com.android.tools.r8.tracereferences.TraceReferencesOptions;
import com.android.tools.r8.utils.IROrdering.IdentityIROrdering;
import com.android.tools.r8.utils.IROrdering.NondeterministicIROrdering;
import com.android.tools.r8.utils.collections.ProgramMethodSet;
import com.android.tools.r8.utils.internal.AssertionUtils;
import com.android.tools.r8.utils.internal.ConsumerUtils;
import com.android.tools.r8.utils.internal.HeapUtils;
import com.android.tools.r8.utils.internal.ListUtils;
import com.android.tools.r8.utils.internal.OptionalBool;
import com.android.tools.r8.utils.internal.QuadConsumer;
import com.android.tools.r8.utils.internal.SetUtils;
import com.android.tools.r8.utils.internal.StringUtils;
import com.android.tools.r8.utils.internal.ThrowingConsumer;
import com.android.tools.r8.utils.internal.TriConsumer;
import com.android.tools.r8.utils.internal.TriFunction;
import com.android.tools.r8.utils.internal.collections.Pair;
import com.android.tools.r8.utils.internal.exceptions.Unreachable;
import com.android.tools.r8.utils.internal.structural.Ordered;
import com.android.tools.r8.utils.timing.Timing;
import com.android.tools.r8.verticalclassmerging.VerticalClassMergerOptions;
import com.android.tools.r8.verticalclassmerging.VerticallyMergedClasses;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Predicates;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import com.google.common.collect.Lists;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ObjIntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.objectweb.asm.Opcodes;

public class InternalOptions implements GlobalKeepInfoConfiguration {

  public static final String ALLOW_MIN_API_MINOR_LEVELS_PROPERTY_KEY =
      "com.android.tools.r8.allowMinApiMinorLevels";

  public static boolean allowMinApiMinorLevels =
      parseSystemPropertyOrDefault(ALLOW_MIN_API_MINOR_LEVELS_PROPERTY_KEY, false);

  // Set to true to run compilation in a single thread and without randomly shuffling the input.
  // This makes life easier when running R8 in a debugger.
  public static final boolean DETERMINISTIC_DEBUGGING =
      System.getProperty("com.android.tools.r8.deterministicdebugging") != null;

  // Use a MethodCollection where most interleavings between reading and mutating is caught.
  public static final boolean USE_METHOD_COLLECTION_CONCURRENCY_CHECKED = false;

  // Time millis for 1980-02-01 00:00:00 UTC for zip entries, see b/552636378.
  public static final long CONSTANT_TIME_FOR_ZIP_ENTRIES = 318211200000L;

  public enum LineNumberOptimization {
    OFF,
    ON;

    public boolean isOff() {
      return this == OFF;
    }

    public boolean isOn() {
      return this == ON;
    }
  }

  public enum DesugarState {
    OFF,
    ON;

    public boolean isOff() {
      return this == OFF;
    }

    public boolean isOn() {
      return this == ON;
    }
  }

  public CfVersion getSupportedCfVersion() {
    if (getTestingOptions().supportedCfVersionForTesting != null) {
      return getTestingOptions().supportedCfVersionForTesting;
    }
    return CfVersion.V27;
  }

  public static final int SUPPORTED_DEX_VERSION =
      AndroidApiLevel.MAIN.getDexVersion().getIntValue();

  public static final int ASM_VERSION = Opcodes.ASM9;

  public final DexItemFactory itemFactory;

  public DexItemFactory dexItemFactory() {
    return itemFactory;
  }

  // Internal state signifying that the compilation is cancelled.
  // The state can only ever transition from false to true.
  private final AtomicBoolean cancelled = new AtomicBoolean(false);
  public CancelCompilationChecker cancelCompilationChecker = null;
  public AndroidResourceProvider androidResourceProvider = null;
  public AndroidResourceConsumer androidResourceConsumer = null;

  public ResourceShrinkerConfiguration resourceShrinkerConfiguration =
      ResourceShrinkerConfiguration.DEFAULT_CONFIGURATION;
  public boolean removeUnreadKeptRClassResources =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.removeUnreadKeptRClassResources", true);

  public boolean checkIfCancelled() {
    if (cancelCompilationChecker == null) {
      assert !cancelled.get();
      return false;
    }
    if (cancelled.get()) {
      return true;
    }
    if (cancelCompilationChecker.cancel()) {
      cancelled.set(true);
      return true;
    }
    // The expected path is for no cancel to happen, thus return false here even though a cancel
    // may have happened since the above check. Either next print phase will see the change or the
    // task is done now.
    return false;
  }

  public boolean hasFeatureSplitConfiguration() {
    return featureSplitConfiguration != null;
  }

  public FeatureSplitConfiguration getFeatureSplitConfiguration() {
    return featureSplitConfiguration;
  }

  public void setFeatureSplitConfiguration(FeatureSplitConfiguration featureSplitConfiguration) {
    this.featureSplitConfiguration = featureSplitConfiguration;
  }

  public boolean hasProguardConfiguration() {
    return proguardConfiguration != null;
  }

  public boolean isOptimizedResourceShrinking() {
    if (androidResourceProvider == null) {
      return false;
    }
    return resourceShrinkerConfiguration.isOptimizedShrinking()
        || partialSubCompilationConfiguration != null;
  }

  public ProguardConfiguration getProguardConfiguration() {
    return proguardConfiguration;
  }

  private final ProguardConfiguration proguardConfiguration;
  public final Reporter reporter;

  private Collection<KeepSpecificationSource> keepSpecificationSources = Collections.emptyList();

  // TODO(zerny): Make this private-final once we have full program-consumer support.
  public ProgramConsumer programConsumer = null;

  public ProgramClassConflictResolver programClassConflictResolver = null;

  private GlobalSyntheticsConsumer globalSyntheticsConsumer = null;
  private SyntheticInfoConsumer syntheticInfoConsumer = null;

  public Consumer<? super D8BuildMetadata> d8BuildMetadataConsumer = null;
  public Consumer<? super R8BuildMetadata> r8BuildMetadataConsumer = null;
  public String buildMetadataVersion = Version.LABEL;
  public DataResourceConsumer dataResourceConsumer;
  private FeatureSplitConfiguration featureSplitConfiguration;

  public List<Consumer<InspectorImpl>> outputInspections = Collections.emptyList();

  private ThreadingModule lazyThreadingModule = null;

  // Constructor for testing and/or other utilities.
  public InternalOptions() {
    reporter = new Reporter();
    itemFactory = new DexItemFactory();
    proguardConfiguration = null;
    enableTreeShaking = false;
    enableMinification = false;
    instrumentationOptions = new InstrumentationOptions(this);
  }

  // Constructor for D8, L8, Lint and other non-shrinkers.
  public InternalOptions(DexItemFactory factory, Reporter reporter) {
    assert reporter != null;
    assert factory != null;
    this.reporter = reporter;
    itemFactory = factory;
    proguardConfiguration = null;
    enableTreeShaking = false;
    enableMinification = false;
    disableGlobalOptimizations();
    instrumentationOptions = new InstrumentationOptions(this);
  }

  // Constructor for R8.
  public InternalOptions(
      CompilationMode mode, ProguardConfiguration proguardConfiguration, Reporter reporter) {
    assert reporter != null;
    assert proguardConfiguration != null;
    this.debug = mode == CompilationMode.DEBUG;
    this.reporter = reporter;
    this.proguardConfiguration = proguardConfiguration;
    itemFactory = proguardConfiguration.getDexItemFactory();
    enableTreeShaking = proguardConfiguration.isShrinking();
    enableMinification = proguardConfiguration.isObfuscating();
    instrumentationOptions = new InstrumentationOptions(this);

    if (!proguardConfiguration.isOptimizing()) {
      // TODO(b/171457102): Avoid the need for this.
      // -dontoptimize disables optimizations by flipping related flags.
      disableAllOptimizations();
    }
    if (debug) {
      assert !isMinifying();
      assert !isOptimizing();
      keepDebugRelatedInformation();
    }
    if (proguardConfiguration.isProtoShrinkingEnabled()) {
      enableProtoShrinking();
    }
  }

  public ThreadingModule getThreadingModule() {
    if (lazyThreadingModule == null) {
      lazyThreadingModule = ThreadingModuleLoader.load().create();
    }
    return lazyThreadingModule;
  }

  public Collection<KeepSpecificationSource> getKeepSpecifications() {
    return keepSpecificationSources;
  }

  public void setKeepSpecificationSources(Collection<KeepSpecificationSource> specifications) {
    keepSpecificationSources = specifications;
  }

  private void keepDebugRelatedInformation() {
    assert !proguardConfiguration.isObfuscating();
    getProguardConfiguration().getKeepAttributes().sourceFile = true;
    getProguardConfiguration().getKeepAttributes().sourceDebugExtension = true;
  }

  void enableProtoShrinking() {
    enableFieldBitAccessAnalysis = true;
    protoShrinking.enableGeneratedMessageLiteShrinking = true;
    protoShrinking.enableGeneratedMessageLiteBuilderShrinking = true;
    protoShrinking.enableGeneratedExtensionRegistryShrinking = true;
    protoShrinking.enableEnumLiteProtoShrinking = true;
    protoShrinking.enableLargeProtoEnumRewriting = true;
  }

  void disableAllOptimizations() {
    disableGlobalOptimizations();
    enableNameReflectionOptimization = false;
  }

  public void disableGlobalOptimizations() {
    enableClassInlining = false;
    enableDevirtualization = false;
    enableEnumUnboxing = false;
    outline.enabled = false;
    enableEnumValueOptimization = false;
    enableSideEffectAnalysis = false;
    enableTreeShakingOfLibraryMethodOverrides = false;
    enableInitializedClassesAnalysis = false;
    callSiteOptimizationOptions.disableOptimization();
    verticalClassMergerOptions.disable();
  }

  // Configure options according to platform build assumptions.
  // See go/r8platformflag and b/232073181.
  public void configureAndroidPlatformBuild(boolean isAndroidPlatformBuild) {
    assert !addAndroidPlatformBuildToMarker;
    if (isAndroidPlatformBuild) {
      apiModelingOptions().disableApiModeling();
      disableBackportsAndReportIfTriggered = true;
      addAndroidPlatformBuildToMarker = true;
      processCovariantReturnTypeAnnotations = true;
    }
  }

  private long heapDumpId = -1;
  public String perfettoTraceDumpDirectory =
      System.getProperty("com.android.tools.r8.dumptracetodirectory");
  public String perfettoTraceDumpFile = System.getProperty("com.android.tools.r8.dumptracetofile");
  public final int perfettoTraceThreads =
      SystemPropertyUtils.parseSystemPropertyOrDefault("com.android.tools.r8.trace.threads", -1);
  public boolean perfettoTraceLite =
      SystemPropertyUtils.parseSystemPropertyOrDefault("com.android.tools.r8.trace.lite", false);
  // A negative value means unset, see getPerfettoTraceMinValueMs().
  public int perfettoTraceMinValueMs =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.trace.minvalue_ms", -1);

  public int getPerfettoTraceMinValueMs() {
    if (perfettoTraceMinValueMs >= 0) {
      return perfettoTraceMinValueMs;
    }
    return perfettoTraceLite ? 2 : 0;
  }

  public boolean printMemory = System.getProperty("com.android.tools.r8.printmemory") != null;

  public void dumpHeap(String name) {
    Path heapDir =
        SystemPropertyUtils.parsePathFromSystemProperty("com.android.tools.r8.dumpheaptodirectory");
    if (heapDir == null) {
      return;
    }
    if (heapDumpId == -1) {
      heapDumpId = System.nanoTime();
    }
    HeapUtils.dumpHeap(heapDir.resolve("heap" + heapDumpId + "-" + name + ".hprof"));
  }

  public boolean isPerfettoTracingEnabled() {
    return (perfettoTraceDumpDirectory != null || perfettoTraceDumpFile != null)
        && partialSubCompilationConfiguration == null;
  }

  public boolean disableAdditionalDebuggerSupport =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.disableAdditionalDebuggerSupport", false);

  // TODO(b/340669208): Figure out if this should be default behavior.
  public boolean ensureJvmCompatibleStepOutBehavior =
      !disableAdditionalDebuggerSupport
          || System.getProperty("com.android.tools.r8.enableJvmCompatibleStepOutBehavior") != null
          || System.getenv("R8_ENABLE_JVM_COMPATIBLE_STEP_OUT_BEHAVIOR") != null;

  // Flags to toggle if DEX code objects should pass-through without IR processing.
  public boolean passthroughDexCode = false;
  public boolean enableDexToDexCodeOptimizations =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.enableDexToDexCodeOptimizations", false);

  // Flag to toggle the conversion of PC based debug info to native debug info. This should only
  // make a difference in D8 when the input contains DEX and the line number optimization does not
  // run (i.e., when the compilation does not have a map output).
  //
  // This is disabled since embedded PC uses DEX PC + 1 as line number for each instruction.
  public boolean convertPcBasedDebugInfoToNative =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.convertPcBasedDebugInfoToNative", false);

  public static class NeverMergeGroup<T> {
    private final List<T> prefixes;
    private final List<T> exceptionPrefixes;

    NeverMergeGroup(List<T> prefixes, List<T> exceptionPrefixes) {
      this.prefixes = prefixes;
      this.exceptionPrefixes = exceptionPrefixes;
    }

    public List<T> getPrefixes() {
      return prefixes;
    }

    public List<T> getExceptionPrefixes() {
      return exceptionPrefixes;
    }

    public <R> NeverMergeGroup<R> map(Function<T, R> fn) {
      return new NeverMergeGroup<>(
          prefixes.stream().map(fn).collect(Collectors.toList()),
          exceptionPrefixes.stream().map(fn).collect(Collectors.toList()));
    }
  }

  // Flag to toggle if the prefix based merge restriction should be enforced.
  public boolean enableNeverMergePrefixes = true;
  public NeverMergeGroup<String> neverMerge =
      new NeverMergeGroup<>(ImmutableList.of("j$."), ImmutableList.of("java."));

  public boolean classpathInterfacesMayHaveStaticInitialization = false;
  public boolean libraryInterfacesMayHaveStaticInitialization = false;

  // Optimization-related flags. These should conform to -dontoptimize and disableAllOptimizations.
  public boolean enableFieldBitAccessAnalysis =
      System.getProperty("com.android.tools.r8.fieldBitAccessAnalysis") != null;
  public boolean enableFieldAssignmentTracker = true;
  public boolean enableFieldValueAnalysis = true;
  public boolean enableUnusedInterfaceRemoval = true;
  public boolean enableDevirtualization = true;
  public boolean enableEnumUnboxing = true;
  public boolean enableAtomicUpdaterOptimization =
      parseSystemPropertyOrDefault("com.android.tools.r8.enableAtomicUpdaterOptimization", true);
  public boolean enableSimpleInliningConstraints = true;
  public final int simpleInliningConstraintThreshold = 1;
  public boolean enableClassInlining = true;
  public boolean enableInitializedClassesAnalysis = true;
  public boolean enableSideEffectAnalysis = true;
  public boolean enableDeterminismAnalysis = true;
  public boolean enableServiceLoaderRewriting = true;
  public boolean allowServiceLoaderRewritingPinnedTypes =
      System.getProperty("com.android.tools.r8.allowServiceLoaderRewritingPinnedTypes") != null;
  public boolean enableNameReflectionOptimization = true;
  public boolean enableStringConcatenationOptimization = true;
  public boolean enableStringConcatInstruction =
      System.getProperty("com.android.tools.r8.enableStringConcatInstruction") != null;
  // Enabled only for R8 (not D8).
  public boolean enableTreeShakingOfLibraryMethodOverrides = false;
  public boolean encodeChecksums = false;
  public BiPredicate<String, Long> dexClassChecksumFilter = (name, checksum) -> true;
  public boolean readDebugSetFileEvent = false;
  public boolean disableL8AnnotationRemoval =
      System.getProperty("com.android.tools.r8.disableL8AnnotationRemoval") != null;

  public int callGraphLikelySpuriousCallEdgeThreshold = 50;

  public int verificationSizeLimitInBytes() {
    if (testing.verificationSizeLimitInBytesOverride > -1) {
      return testing.verificationSizeLimitInBytesOverride;
    }
    // For CF we use the defined limit in the spec. For DEX we use the limit of the static verifier
    // https://android.googlesource.com/platform/art/+/android10-release/compiler/compiler.cc#48
    return isGeneratingClassFiles() ? 65534 : 16383;
  }

  public int minimumVerificationSizeLimitInBytes() {
    if (testing.verificationSizeLimitInBytesOverride > -1) {
      return testing.verificationSizeLimitInBytesOverride;
    }
    return 16383;
  }

  // We assume options will always be created on the main thread.
  public Thread mainThread = Thread.currentThread();

  public boolean enableSwitchRewriting = true;
  public boolean enableStringSwitchConversion = true;
  public int minimumStringSwitchSize = 3;
  public boolean enableEnumValueOptimization = true;
  public boolean enableEnumSwitchMapRemoval = true;
  public final OutlineOptions outline = new OutlineOptions();
  public boolean enableInitializedClassesInInstanceMethodsAnalysis = true;
  public boolean enableRedundantLoadAndStoreElimination = true;
  // TODO(b/138917494): Disable until we have numbers on potential performance penalties.
  public boolean enableRedundantConstNumberOptimization = false;
  public boolean enableLoopUnrolling = true;

  // TODO(b/237567012): Remove when resolved.
  public boolean enableCheckAllInstructionsDuringStackMapVerification = false;

  // Number of threads to use while processing the dex files.
  public int threadCount = DETERMINISTIC_DEBUGGING ? 1 : ThreadUtils.NOT_SPECIFIED;
  // Verbose output.
  public boolean verbose = false;
  // Throw exception if there is a warning about invalid debug info.
  public boolean invalidDebugInfoFatal = false;
  // Don't gracefully recover from invalid debug info.
  public boolean invalidDebugInfoStrict =
      System.getProperty("com.android.tools.r8.strictdebuginfo") != null;

  public boolean ignoreJavaLibraryOverride = false;

  // When dexsplitting we ignore main dex classes missing in the application. These will be
  // fused together by play store when shipped for pre-L devices.
  public boolean ignoreMainDexMissingClasses = false;

  // Boolean value indicating that byte code pass through may be enabled.
  public boolean enableCfByteCodePassThrough = false;

  // TODO(b/293591931): Remove this flag when records are stable in Platform
  //  Flag to allow record annotations in DEX. See b/231930852 for context.
  public boolean emitRecordAnnotationsInDex =
      System.getProperty("com.android.tools.r8.emitRecordAnnotationsInDex") != null;
  // This flag to allows platform to disable partial desugaring, so when the annotation is set
  // platform can use the invoke-dynamic for records.
  public boolean recordPartialDesugaring =
      System.getProperty("com.android.tools.r8.disableRecordPartialDesugaring") == null;

  // Flag to allow nest annotations in DEX. See b/231930852 for context.
  public boolean emitNestAnnotationsInDex =
      System.getProperty("com.android.tools.r8.emitNestAnnotationsInDex") != null;
  // Flag to allow force nest desugaring, even if natively supported on the chosen API level.
  public boolean forceNestDesugaring =
      System.getProperty("com.android.tools.r8.forceNestDesugaring") != null;
  // Flag to use legacy generation of -IA classes for nests (only for Platform until aosp/3241282
  // lands).
  public boolean legacyNestDesugaringIAClasses =
      System.getProperty("com.android.tools.r8.legacyNestDesugaringIAClasses") != null;

  // TODO(b/293591931): Remove this flag.
  // Flag to allow permitted subclasses annotations in DEX. See b/231930852 for context.
  public boolean emitPermittedSubclassesAnnotationsInDex =
      System.getProperty("com.android.tools.r8.emitPermittedSubclassesAnnotationsInDex") != null;

  // TODO(b/458640215): Remove setting this flag through a system property now it is enabled by
  //  default in debug mode.
  public boolean emitLambdaMethodAnnotations =
      System.getProperty("com.android.tools.r8.emitLambdaMethodAnnotations") != null;
  // TODO(b/464478094): Flag to disable generation of LambdaMethod annotations.
  public boolean disableLambdaMethodAnnotations =
      System.getProperty("com.android.tools.r8.disableLambdaMethodAnnotations") != null;

  // TODO(b/547484295): Remove this flag.
  public boolean alwaysAllow64KTypeIds =
      System.getProperty("com.android.tools.r8.alwaysAllow64KTypeIds") != null;
  // TODO(b/548528931): Remove this flag.
  public boolean alwaysAllow64KFieldIds =
      System.getProperty("com.android.tools.r8.alwaysAllow64KFieldIds") != null;

  private DumpInputFlags dumpInputFlags = DumpInputFlags.getDefault();

  // Contain the contents of the build properties file from the compiler command.
  public DumpOptions dumpOptions;

  public Tool tool = null;

  // Hidden marker for classes.dex
  private boolean hasMarker = false;
  private Marker marker;

  public void setMarker(Marker marker) {
    this.hasMarker = true;
    this.marker = marker;
  }

  public Marker getMarker() {
    if (hasMarker) {
      return marker;
    }
    return createMarker(getMarkerTool());
  }

  public Tool getMarkerTool() {
    assert tool != null;
    if (tool == Tool.D8 && enableDexToDexCodeOptimizations) {
      return Tool.D8ReOpt;
    }
    if (tool == Tool.R8 && partialSubCompilationConfiguration != null) {
      return Tool.R8Partial;
    }
    return tool;
  }

  // Compute the marker to be placed in the main dex file.
  private Marker createMarker(Tool tool) {
    Marker marker =
        new Marker(tool)
            .setVersion(Version.LABEL)
            .setCompilationMode(debug ? CompilationMode.DEBUG : CompilationMode.RELEASE)
            .setBackend(isGeneratingClassFiles() ? Backend.CF : Backend.DEX)
            .setHasChecksums(encodeChecksums);
    // The marker records the min API if any desugaring happens or if the compiler generates dex
    // since the output depends on the min API in this case. There is basically no min API entry
    // in R8 cf to cf.
    if (isGeneratingDex() || desugarState == DesugarState.ON) {
      marker.setMinApi(getMinApiLevel());
    }
    if (libraryDesugaringOptions.hasIdentifier()) {
      marker.setDesugaredLibraryIdentifiers(libraryDesugaringOptions.getIdentifier());
    }
    if (Version.isDevelopmentVersion()) {
      marker.setSha1(VersionProperties.INSTANCE.getSha());
    }
    if (tool == Tool.R8) {
      marker.setR8Mode(forceProguardCompatibility ? "compatibility" : "full");
    }
    if (addAndroidPlatformBuildToMarker) {
      marker.setAndroidPlatformBuild();
    }
    return marker;
  }

  public void setDumpInputFlags(DumpInputFlags dumpInputFlags) {
    this.dumpInputFlags = dumpInputFlags;
  }

  public boolean hasConsumer() {
    return programConsumer != null;
  }

  public InternalOutputMode getInternalOutputMode() {
    assert hasConsumer();
    if (isGeneratingDexIndexed()) {
      return InternalOutputMode.DexIndexed;
    } else if (isGeneratingDexFilePerClassFile()) {
      return InternalOutputMode.DexFilePerClassFile;
    } else if (isGeneratingClassFiles()) {
      return InternalOutputMode.ClassFile;
    }
    throw new UnsupportedOperationException("Cannot find internal output mode.");
  }

  public boolean hasGlobalSyntheticsConsumer() {
    return globalSyntheticsConsumer != null;
  }

  public GlobalSyntheticsConsumer getGlobalSyntheticsConsumer() {
    return globalSyntheticsConsumer;
  }

  public void setGlobalSyntheticsConsumer(GlobalSyntheticsConsumer globalSyntheticsConsumer) {
    this.globalSyntheticsConsumer = globalSyntheticsConsumer;
  }

  public void setSyntheticInfoConsumer(SyntheticInfoConsumer syntheticInfoConsumer) {
    this.syntheticInfoConsumer = syntheticInfoConsumer;
  }

  public SyntheticInfoConsumer getSyntheticInfoConsumer() {
    return syntheticInfoConsumer;
  }

  public boolean shouldKeepStackMapTable() {
    assert hasProguardConfiguration();
    return getProguardConfiguration().getKeepAttributes().stackMapTable;
  }

  public boolean shouldRerunEnqueuer() {
    return isShrinking() || isMinifying() || getProguardConfiguration().hasApplyMappingFile();
  }

  public boolean isGeneratingDex() {
    return isGeneratingDexIndexed() || isGeneratingDexFilePerClassFile();
  }

  public boolean isGeneratingDexIndexed() {
    return programConsumer instanceof DexIndexedConsumer;
  }

  public boolean isGeneratingDexFilePerClassFile() {
    return programConsumer instanceof DexFilePerClassFileConsumer;
  }

  public boolean isGeneratingClassFiles() {
    return programConsumer instanceof ClassFileConsumer;
  }

  public boolean isDesugaring() {
    return desugarState.isOn();
  }

  public boolean isCfDesugaring() {
    return isGeneratingClassFiles() && desugarState.isOn();
  }

  public DexIndexedConsumer getDexIndexedConsumer() {
    return (DexIndexedConsumer) programConsumer;
  }

  public DexFilePerClassFileConsumer getDexFilePerClassFileConsumer() {
    return (DexFilePerClassFileConsumer) programConsumer;
  }

  public ClassFileConsumer getClassFileConsumer() {
    return (ClassFileConsumer) programConsumer;
  }

  public void signalFinishedToConsumers() {
    signalFinishedToConsumers(Timing.empty());
  }

  public void signalFinishedToConsumers(Timing timing) {
    if (programConsumer != null) {
      timing.begin("Signal program consumer finished");
      programConsumer.finished(reporter);
      timing.end();

      if (dataResourceConsumer != null) {
        timing.begin("Signal data resource consumer finished");
        dataResourceConsumer.finished(reporter);
        timing.end();
      }
    }
    if (hasFeatureSplitConfiguration()) {
      timing.begin("Signal feature split consumers finished");
      for (FeatureSplit featureSplit : getFeatureSplitConfiguration().getFeatureSplits()) {
        ProgramConsumer programConsumer = featureSplit.getProgramConsumer();
        if (programConsumer != null) {
          programConsumer.finished(reporter);
          DataResourceConsumer dataResourceConsumer = programConsumer.getDataResourceConsumer();
          if (dataResourceConsumer != null) {
            dataResourceConsumer.finished(reporter);
          }
        }
      }
      timing.end();
    }
    if (desugarGraphConsumer != null) {
      timing.begin("Signal desugar graph consumer finished");
      desugarGraphConsumer.finished();
      timing.end();
    }
    if (resourceShrinkerConfiguration.getDebugConsumer() != null) {
      timing.begin("Signal resource shrinker configuration finished");
      resourceShrinkerConfiguration.getDebugConsumer().finished(reporter);
      timing.end();
    }
  }

  public boolean shouldDesugarNests() {
    return !canUseNestBasedAccess();
  }

  public enum DesugarRecordState {
    OFF,
    PARTIAL,
    FULL;

    public boolean isFull() {
      return this == FULL;
    }

    public boolean isNotOff() {
      return this != OFF;
    }
  }

  public DesugarRecordState desugarRecordState() {
    if (desugarState.isOff()) {
      return DesugarRecordState.OFF;
    }
    // The class java.lang.Record is present from U with a GC issue so we enable from V.
    if (hasFeaturePresentFrom(AndroidApiLevel.V) && recordPartialDesugaring) {
      return DesugarRecordState.PARTIAL;
    }
    return emitRecordAnnotationsInDex ? DesugarRecordState.OFF : DesugarRecordState.FULL;
  }

  public boolean canUseDesugarBufferCovariantReturnType() {
    return hasFeaturePresentFrom(AndroidApiLevel.Q);
  }

  public boolean shouldDesugarBufferCovariantReturnType() {
    return !canUseDesugarBufferCovariantReturnType();
  }

  public boolean shouldDesugarVarHandle() {
    return desugarState.isOn() && !canUseVarHandle() && enableVarHandleDesugaring;
  }

  public Set<String> extensiveLoggingFilter = getExtensiveLoggingFilter();
  public Set<String> extensiveInterfaceMethodMinifierLoggingFilter =
      getExtensiveInterfaceMethodMinifierLoggingFilter();

  private AndroidApiLevel minApiLevel = AndroidApiLevel.getDefault();
  // Skipping min_api check and compiling an intermediate result intended for later merging.
  // Intermediate builds also emits or update synthesized classes mapping.
  public boolean intermediate = false;
  private boolean addAndroidPlatformBuildToMarker = false;
  public boolean retainCompileTimeAnnotations = true;
  public boolean ignoreBootClasspathEnumsForMaindexTracing =
      System.getProperty("com.android.tools.r8.ignoreBootClasspathEnumsForMaindexTracing") != null;
  public boolean pruneNonVissibleAnnotationClasses =
      System.getProperty("com.android.tools.r8.pruneNonVissibleAnnotationClasses") != null;
  public boolean enableXmlInlining =
      System.getProperty("com.android.tools.r8.enableXmlInlining") != null;
  // Enable color inlining in code, i.e `getResources().getColor(..)`.
  public boolean enableColorInlining =
      System.getProperty("com.android.tools.r8.enableColorInlining") != null;

  // Enable pruning manifest entries with exported: false if no intent-filters or direct code usage.
  public boolean enableManifestPruning =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.enableManifestPruning", false);

  public boolean enableResourceIdPruning =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.enableResourceIdPruning", false);

  // Under optimized resource shrinking, keep resources looked up with constant names through
  // live calls to Resources.getIdentifier(String, String, String).
  public boolean enableResourceGetIdentifierTracing =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.enableResourceGetIdentifierTracing", true);

  // Under optimized resource shrinking, collapse identical res/ files and rewrite resource table
  // file references to point to a single canonical file. Keep disabled until an aapt2 release
  // happens that works with duplicate paths.
  public boolean enableResourceFileDeduplication =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.enableResourceFileDeduplication", false);

  // Flag to turn on/offLoad/store optimization in the Cf back-end.
  public boolean enableLoadStoreOptimization = true;
  // Flag to turn on/off desugaring in D8/R8.
  public DesugarState desugarState = DesugarState.ON;
  // Flag to turn on/off partial VarHandle desugaring.
  public boolean enableVarHandleDesugaring = false;
  // Flag to turn on/off partial Type switch desugaring.
  public boolean enableTypeSwitchDesugaring = true;
  // Flag to turn off backport methods (and report errors if triggered).
  public boolean disableBackportsAndReportIfTriggered = false;
  // Flag to turn on/off reduction of nest to improve class merging optimizations.
  public boolean enableNestReduction = true;
  // Defines interface method rewriter behavior.
  public OffOrAuto interfaceMethodDesugaring = OffOrAuto.Auto;
  // Defines try-with-resources rewriter behavior.
  public OffOrAuto tryWithResourcesDesugaring = OffOrAuto.Auto;
  // Flag to turn on/off processing of @dalvik.annotation.codegen.CovariantReturnType and
  // @dalvik.annotation.codegen.CovariantReturnType$CovariantReturnTypes.
  public boolean processCovariantReturnTypeAnnotations = true;

  public boolean loadAllClassDefinitions = false;

  // Whether or not to check for valid multi-dex builds.
  //
  // For min-api levels that did not support native multi-dex the user should provide a main dex
  // list. However, DX, didn't check that this was the case. Therefore, for CompatDX we have a flag
  // to disable the check that the build makes sense for multi-dexing.
  public boolean enableMainDexListCheck = true;

  private final boolean enableTreeShaking;
  private final boolean enableMinification;

  public AndroidApiLevel getMinApiLevel() {
    // If compiling to CF with no desugaring then we should not inspect the min-api.
    // For now we assert the API level for non-desugared CF is B, but it would be better to never
    // access the min-api in those cases.
    assert desugarState.isOn() || isGeneratingDex() || minApiLevel.equals(AndroidApiLevel.B);
    return minApiLevel;
  }

  public void setMinApiLevel(AndroidApiLevel minApiLevel) {
    assert minApiLevel != null;
    this.minApiLevel = minApiLevel;
  }

  public boolean isOptimizing() {
    return hasProguardConfiguration() && getProguardConfiguration().isOptimizing();
  }

  public boolean isRelease() {
    return !debug;
  }

  public boolean isShrinking() {
    assert proguardConfiguration == null
        || enableTreeShaking == proguardConfiguration.isShrinking();
    return enableTreeShaking;
  }

  public boolean isMinifying() {
    assert proguardConfiguration == null
        || enableMinification == proguardConfiguration.isObfuscating();
    return enableMinification;
  }

  @Override
  public boolean isCodeReplacementDecoupledFromOptimization() {
    return getTestingOptions().decoupleCodeReplacementFromOptimization;
  }

  @Override
  public boolean isFinalModificationDecoupledFromOptimization() {
    return getTestingOptions().decoupleFinalModificationFromOptimization;
  }

  @Override
  public boolean isTreeShakingEnabled() {
    return isShrinking();
  }

  @Override
  public boolean isMinificationEnabled() {
    return isMinifying();
  }

  @Override
  public boolean isOptimizationEnabled() {
    return isOptimizing();
  }

  /**
   * Returns the selected package obfuscation mode. This never returns {@link
   * PackageObfuscationMode#DEFAULT}.
   */
  @Override
  public PackageObfuscationMode getPackageObfuscationMode() {
    if (debug || proguardConfiguration == null || getLibraryDesugaringOptions().isL8()) {
      return PackageObfuscationMode.NONE;
    }
    if (isForceProguardCompatibilityEnabled() && !isMinifying()) {
      return PackageObfuscationMode.NONE;
    }
    PackageObfuscationMode packageObfuscationMode =
        proguardConfiguration.getPackageObfuscationMode();
    if (packageObfuscationMode.isNone()) {
      return getPackageObfuscationModeForNone();
    }
    if (packageObfuscationMode.isDefault()) {
      if (isGeneratingClassFiles() && !getTestingOptions().enableRepackagingByDefaultForCf) {
        return getPackageObfuscationModeForNone();
      }
      return PackageObfuscationMode.REPACKAGE;
    }
    assert packageObfuscationMode.isFlattenPackageHierarchy()
        || packageObfuscationMode.isRepackageClasses();
    return packageObfuscationMode;
  }

  private PackageObfuscationMode getPackageObfuscationModeForNone() {
    return isMinifying() ? PackageObfuscationMode.MINIFICATION : PackageObfuscationMode.NONE;
  }

  @Override
  public boolean isForceProguardCompatibilityEnabled() {
    return forceProguardCompatibility;
  }

  public boolean isFullMode() {
    return !isForceProguardCompatibilityEnabled();
  }

  public boolean parseSignatureAttribute() {
    return !hasProguardConfiguration()
        || getProguardConfiguration().getKeepAttributes().signature
        || partialCompilationConfiguration != null
        || getTestingOptions().enableEmbeddedKeepAnnotations;
  }

  @Override
  public boolean isForceKeepSignatureAttributeEnabled() {
    return !hasProguardConfiguration()
        || (isForceProguardCompatibilityEnabled()
            && proguardConfiguration.getKeepAttributes().signature);
  }

  @Override
  public boolean isForceKeepExceptionsAttributeEnabled() {
    if (!hasProguardConfiguration()) {
      return true;
    }
    if (proguardConfiguration.getKeepAttributes().exceptions) {
      return isForceProguardCompatibilityEnabled() || !isShrinking();
    }
    return false;
  }

  @Override
  public boolean isForceKeepMethodParametersAttributeEnabled() {
    if (!hasProguardConfiguration()) {
      return true;
    }
    if (proguardConfiguration.getKeepAttributes().methodParameters) {
      return isForceProguardCompatibilityEnabled() || !isShrinking();
    }
    return false;
  }

  @Override
  public boolean isKeepEnclosingMethodAttributeEnabled() {
    return proguardConfiguration.getKeepAttributes().enclosingMethod;
  }

  @Override
  public boolean isKeepInnerClassesAttributeEnabled() {
    return proguardConfiguration.getKeepAttributes().innerClasses;
  }

  @Override
  public boolean isKeepRuntimeInvisibleAnnotationsEnabled() {
    return proguardConfiguration.getKeepAttributes().runtimeInvisibleAnnotations;
  }

  @Override
  public boolean isKeepRuntimeInvisibleParameterAnnotationsEnabled() {
    return proguardConfiguration.getKeepAttributes().runtimeInvisibleParameterAnnotations;
  }

  @Override
  public boolean isKeepRuntimeVisibleAnnotationsEnabled() {
    return proguardConfiguration.getKeepAttributes().runtimeVisibleAnnotations;
  }

  @Override
  public boolean isKeepRuntimeVisibleParameterAnnotationsEnabled() {
    return proguardConfiguration.getKeepAttributes().runtimeVisibleParameterAnnotations;
  }

  @Override
  public boolean isKeepRuntimeVisibleTypeAnnotationsEnabled() {
    return proguardConfiguration.getKeepAttributes().runtimeVisibleTypeAnnotations;
  }

  @Override
  public boolean isKeepRuntimeInvisibleTypeAnnotationsEnabled() {
    return proguardConfiguration.getKeepAttributes().runtimeInvisibleTypeAnnotations;
  }

  @Override
  public boolean isKeepPermittedSubclassesEnabled() {
    return proguardConfiguration == null
        || proguardConfiguration.getKeepAttributes().permittedSubclasses;
  }

  @Override
  public boolean isCheckKotlinMetadataDiscardedEnabled() {
    return proguardConfiguration != null
        && proguardConfiguration.isCheckKotlinMetadataDiscardedEnabled();
  }

  /**
   * If any non-static class merging is enabled, information about types referred to by instanceOf
   * and check cast instructions needs to be collected.
   */
  public boolean isClassMergingExtensionRequired(AppView<?> appView) {
    WholeProgramOptimizations wholeProgramOptimizations = WholeProgramOptimizations.ON;
    return horizontalClassMergerOptions.isEnabled(wholeProgramOptimizations)
        && !horizontalClassMergerOptions.isRestrictedToSynthetics(appView);
  }

  @Override
  public boolean isAccessModificationEnabled() {
    return accessModifierOptions.isAccessModificationEnabled();
  }

  public boolean getDefaultValueForAccessModification() {
    return testing.allowAccessModificationInKeepRule;
  }

  public boolean getDefaultValueForCodeReplacement() {
    return testing.allowCodeReplacementInKeepRule;
  }

  public boolean getDefaultValueForFinalModification() {
    return testing.allowFinalModificationInKeepRule;
  }

  @Override
  public boolean isMethodStaticizingEnabled() {
    return callSiteOptimizationOptions().isMethodStaticizingEnabled();
  }

  public boolean keepInnerClassStructure() {
    return getProguardConfiguration().getKeepAttributes().signature
        || getProguardConfiguration().getKeepAttributes().innerClasses;
  }

  public boolean canUseInputStackMaps() {
    return testing.readInputStackMaps ? testing.readInputStackMaps : isGeneratingClassFiles();
  }

  public boolean ignoreUnusedProguardRules = false;
  public boolean ignoreMissingClasses = false;
  public boolean reportMissingClassesInEnclosingMethodAttribute = false;
  public boolean reportMissingClassesInInnerClassAttributes = false;
  public boolean reportMissingClassesInPermittedSubclassesAttributes = false;
  public boolean disableGenericSignatureValidation = false;
  public boolean disableInnerClassSeparatorValidationWhenRepackaging = false;

  // EXPERIMENTAL flag to get behaviour as close to Proguard as possible.
  public boolean forceProguardCompatibility = false;
  public boolean protectApiSurface = false;
  public AssertionConfigurationWithDefault assertionsConfiguration = null;

  // Don't convert Code objects to IRCode.
  public boolean skipIR = false;

  public boolean debug = false;

  public CompilationMode getCompilationMode() {
    return debug ? CompilationMode.DEBUG : CompilationMode.RELEASE;
  }

  public boolean shouldCompileMethodInDebugMode(ProgramMethod method) {
    return debug || method.isReachabilitySensitive();
  }

  public boolean shouldCompileMethodInReleaseMode(AppView<?> appView, ProgramMethod method) {
    return !shouldCompileMethodInDebugMode(method);
  }

  public boolean shouldProtectApiSurface() {
    return protectApiSurface || isGeneratingClassFiles();
  }

  private final AccessModifierOptions accessModifierOptions = new AccessModifierOptions(this);
  private final KeepRadiusOptions keepRadiusOptions = new KeepRadiusOptions(this);

  private final AssistantOptions assistantOptions = new AssistantOptions(this);

  private final RewriteArrayOptions rewriteArrayOptions = new RewriteArrayOptions();
  private final CallSiteOptimizationOptions callSiteOptimizationOptions =
      new CallSiteOptimizationOptions();
  private final CfCodeAnalysisOptions cfCodeAnalysisOptions = new CfCodeAnalysisOptions();
  private final ClassInlinerOptions classInlinerOptions = new ClassInlinerOptions();
  private final ComposeOptions composeOptions = new ComposeOptions(this);
  private final InlinerOptions inlinerOptions = new InlinerOptions(this);
  private final SingleCallerInlinerOptions singleCallerInlinerOptions =
      new SingleCallerInlinerOptions(this);
  private final HorizontalClassMergerOptions horizontalClassMergerOptions =
      new HorizontalClassMergerOptions();
  private final VerticalClassMergerOptions verticalClassMergerOptions =
      new VerticalClassMergerOptions(this);
  private final OpenClosedInterfacesOptions openClosedInterfacesOptions =
      new OpenClosedInterfacesOptions();
  private final BottomUpOutlinerOptions bottomUpOutlinerOptions = new BottomUpOutlinerOptions();
  private final ProtoShrinkingOptions protoShrinking = new ProtoShrinkingOptions();
  private final RedundantBridgeRemovalOptions redundantBridgeRemovalOptions =
      new RedundantBridgeRemovalOptions();
  private final AndroidApiModelingOptions apiModelTestingOptions =
      new AndroidApiModelingOptions(this);
  private final DesugarSpecificOptions desugarSpecificOptions = new DesugarSpecificOptions();
  private final LibraryDesugaringOptions libraryDesugaringOptions =
      new LibraryDesugaringOptions(this);
  private final MappingComposeOptions mappingComposeOptions = new MappingComposeOptions();
  private ArtProfileOptions artProfileOptions = new ArtProfileOptions(this);
  private StartupOptions startupOptions = new StartupOptions(this);
  private final SyntheticItemsOptions syntheticItemsOptions = new SyntheticItemsOptions();
  private final TraceReferencesOptions traceReferencesOptions = new TraceReferencesOptions();
  private final InstrumentationOptions instrumentationOptions;
  public R8PartialCompilationConfiguration partialCompilationConfiguration =
      R8PartialCompilationConfiguration.disabledConfiguration();
  public R8PartialSubCompilationConfiguration partialSubCompilationConfiguration = null;
  public boolean libraryAnalyzerSubCompilation;
  public final TestingOptions testing = new TestingOptions();

  public List<ProguardConfigurationRule> mainDexKeepRules = ImmutableList.of();
  public boolean minimalMainDex;

  /**
   * Enable usage of InheritanceClassInDexDistributor for multidex legacy builds. This allows
   * distribution of classes to minimize DexOpt LinearAlloc usage by minimizing linking errors
   * during DexOpt and controlling the load of classes with linking issues. This has the consequence
   * of making minimal main dex not absolutely minimal regarding runtime execution constraints
   * because it's adding classes in the main dex to satisfy also DexOpt constraints.
   */
  public boolean enableInheritanceClassInDexDistributor = true;

  public boolean enablePreserveExistingClassToDexDistributor =
      SystemPropertyUtils.parseSystemPropertyOrDefault(
          "com.android.tools.r8.enablePreserveExistingClassToDexDistributor", false);

  public LineNumberOptimization lineNumberOptimization = LineNumberOptimization.ON;

  public RewriteArrayOptions rewriteArrayOptions() {
    return rewriteArrayOptions;
  }

  public CallSiteOptimizationOptions callSiteOptimizationOptions() {
    return callSiteOptimizationOptions;
  }

  public ClassInlinerOptions classInlinerOptions() {
    return classInlinerOptions;
  }

  public InlinerOptions inlinerOptions() {
    return inlinerOptions;
  }

  public HorizontalClassMergerOptions horizontalClassMergerOptions() {
    return horizontalClassMergerOptions;
  }

  public LibraryDesugaringOptions getLibraryDesugaringOptions() {
    return libraryDesugaringOptions;
  }

  public R8PartialD8SubCompilationConfiguration getR8PartialD8SubCompilationOptions() {
    return partialSubCompilationConfiguration != null && partialSubCompilationConfiguration.isD8()
        ? partialSubCompilationConfiguration.asD8()
        : null;
  }

  public R8PartialR8SubCompilationConfiguration getR8PartialR8SubCompilationOptions() {
    return partialSubCompilationConfiguration != null && partialSubCompilationConfiguration.isR8()
        ? partialSubCompilationConfiguration.asR8()
        : null;
  }

  /**
   * Similar to {@link #getLibraryDesugaringOptions()}, except for the D8 compilation in R8 partial,
   * where this deliberately returns the library desugaring options of the outer R8 partial
   * compilation.
   */
  public LibraryDesugaringOptions getSubCompilationLibraryDesugaringOptions() {
    if (partialSubCompilationConfiguration != null && partialSubCompilationConfiguration.isD8()) {
      return partialSubCompilationConfiguration.asD8().getLibraryDesugaringOptions();
    }
    return getLibraryDesugaringOptions();
  }

  public SingleCallerInlinerOptions getSingleCallerInlinerOptions() {
    return singleCallerInlinerOptions;
  }

  public VerticalClassMergerOptions getVerticalClassMergerOptions() {
    return verticalClassMergerOptions;
  }

  public ProtoShrinkingOptions protoShrinking() {
    return protoShrinking;
  }

  public AndroidApiModelingOptions apiModelingOptions() {
    return apiModelTestingOptions;
  }

  public MappingComposeOptions mappingComposeOptions() {
    return mappingComposeOptions;
  }

  public DesugarSpecificOptions desugarSpecificOptions() {
    return desugarSpecificOptions;
  }

  public AccessModifierOptions getAccessModifierOptions() {
    return accessModifierOptions;
  }

  public KeepRadiusOptions getKeepRadiusOptions() {
    return keepRadiusOptions;
  }

  public AssistantOptions getAssistantOptions() {
    return assistantOptions;
  }

  public CfCodeAnalysisOptions getCfCodeAnalysisOptions() {
    return cfCodeAnalysisOptions;
  }

  public ComposeOptions getComposeOptions() {
    return composeOptions;
  }

  public RedundantBridgeRemovalOptions getRedundantBridgeRemovalOptions() {
    return redundantBridgeRemovalOptions;
  }

  public DumpInputFlags getDumpInputFlags() {
    return dumpInputFlags;
  }

  public OpenClosedInterfacesOptions getOpenClosedInterfacesOptions() {
    return openClosedInterfacesOptions;
  }

  public ArtProfileOptions getArtProfileOptions() {
    return artProfileOptions;
  }

  public void setArtProfileOptions(ArtProfileOptions artProfileOptions) {
    this.artProfileOptions = artProfileOptions;
  }

  public StartupOptions getStartupOptions() {
    return startupOptions;
  }

  public void setStartupOptions(StartupOptions startupOptions) {
    this.startupOptions = startupOptions;
  }

  public SyntheticItemsOptions getSyntheticItemsOptions() {
    return syntheticItemsOptions;
  }

  public BottomUpOutlinerOptions getBottomUpOutlinerOptions() {
    return bottomUpOutlinerOptions;
  }

  public TraceReferencesOptions getTraceReferencesOptions() {
    return traceReferencesOptions;
  }

  public InstrumentationOptions getInstrumentationOptions() {
    return instrumentationOptions;
  }

  public TestingOptions getTestingOptions() {
    return testing;
  }

  private static Set<String> getExtensiveLoggingFilter() {
    String property = System.getProperty("com.android.tools.r8.extensiveLoggingFilter");
    if (property != null) {
      ImmutableSet.Builder<String> builder = ImmutableSet.builder();
      StringUtils.splitForEach(property, ';', builder::add);
      return builder.build();
    }
    return ImmutableSet.of();
  }

  private static Set<String> getExtensiveInterfaceMethodMinifierLoggingFilter() {
    String property =
        System.getProperty("com.android.tools.r8.extensiveInterfaceMethodMinifierLoggingFilter");
    if (property != null) {
      ImmutableSet.Builder<String> builder = ImmutableSet.builder();
      StringUtils.splitForEach(property, ';', builder::add);
      return builder.build();
    }
    return ImmutableSet.of();
  }

  public static class InvalidParameterAnnotationInfo {

    final DexMethod method;
    final int expectedParameterCount;
    final int actualParameterCount;

    public InvalidParameterAnnotationInfo(
        DexMethod method, int expectedParameterCount, int actualParameterCount) {
      this.method = method;
      this.expectedParameterCount = expectedParameterCount;
      this.actualParameterCount = actualParameterCount;
    }
  }

  private static class TypeVersionPair {

    final CfVersion version;
    final DexType type;

    TypeVersionPair(CfVersion version, DexType type) {
      this.version = version;
      this.type = type;
    }
  }

  private final Map<Origin, List<TypeVersionPair>> missingEnclosingMembers = new HashMap<>();

  private final Map<Origin, List<InvalidParameterAnnotationInfo>>
      warningInvalidParameterAnnotations = new HashMap<>();

  private final Map<Origin, List<Pair<ProgramMethod, String>>> warningInvalidDebugInfo =
      new HashMap<>();

  private Map<DexType, Pair<DexProgramClass, DexLibraryClass>> warningLibraryProgramDuplicates;

  public void recordLibraryAndProgramDuplicate(
      DexType type, DexProgramClass programClass, DexLibraryClass libraryClass) {
    if (warningLibraryProgramDuplicates != null) {
      warningLibraryProgramDuplicates.computeIfAbsent(
          type, k -> new Pair<>(programClass, libraryClass));
    }
  }

  public void prepareForReportingLibraryAndProgramDuplicates() {
    warningLibraryProgramDuplicates = new ConcurrentHashMap<>();
  }

  public void reportLibraryAndProgramDuplicates(AppView<AppInfoWithLiveness> appViewWithLiveness) {
    assert warningLibraryProgramDuplicates != null;
    if (warningLibraryProgramDuplicates.isEmpty()) {
      warningLibraryProgramDuplicates = null;
      return;
    }
    List<DexType> sortedKeys =
        ListUtils.sort(warningLibraryProgramDuplicates.keySet(), DexType::compareTo);
    for (DexType key : sortedKeys) {
      // Allow for suppression of the duplicates with -dontwarn
      if (appViewWithLiveness.getDontWarnConfiguration().matches(key)) {
        continue;
      }
      // If the type has been pruned from the program then don't issue a diagnostic.
      if (DexProgramClass.asProgramClassOrNull(
              appViewWithLiveness.appInfo().definitionForWithoutExistenceAssert(key))
          == null) {
        continue;
      }
      Pair<DexProgramClass, DexLibraryClass> classes = warningLibraryProgramDuplicates.get(key);
      reporter.info(
          new DuplicateTypeInProgramAndLibraryDiagnostic(
              key.asClassReference(),
              classes.getFirst().getOrigin(),
              classes.getSecond().getOrigin()));
    }
    warningLibraryProgramDuplicates = null;
    reporter.failIfPendingErrors();
  }

  // Don't read code from dex files. Used to extract non-code information from vdex files where
  // the code contains unsupported byte codes.
  public boolean skipReadingDexCode = false;

  // If null, no main-dex list needs to be computed.
  // If non null it must be and passed to the consumer.
  public StringConsumer mainDexListConsumer = null;

  // If null, no proguard map needs to be computed.
  // If non null it must be and passed to the consumer.
  public InternalMapConsumer mapConsumer = null;

  public boolean shouldOutputMappingFile() {
    return mapConsumer != null;
  }

  // If null, no usage information needs to be computed.
  // If non-null, it must be and is passed to the consumer.
  public StringConsumer usageInformationConsumer = null;

  public boolean hasUsageInformationConsumer() {
    return usageInformationConsumer != null;
  }

  // If null, no proguard seeds info needs to be computed.
  // If non null it must be and passed to the consumer.
  public StringConsumer proguardSeedsConsumer = null;

  // If null, no configuration information needs to be printed.
  // If non-null, configuration must be passed to the consumer.
  public StringConsumer configurationConsumer = null;

  // If null, no graph information needs to be provided for the keep/inclusion of classes
  // in the output. If non-null, each edge pertaining to kept parts of the resulting program
  // must be reported to the consumer.
  public GraphConsumer keptGraphConsumer = null;

  // If null, no graph information needs to be provided for the keep/inclusion of classes
  // in the main-dex output. If non-null, each edge pertaining to kept parts in the main-dex output
  // of the resulting program must be reported to the consumer.
  public GraphConsumer mainDexKeptGraphConsumer = null;

  public TraceReferencesNativeReferencesConsumer nativeReferencesConsumer = null;

  // If null, no desugaring dependencies need to be provided. If non-null, each dependency between
  // code objects needed for correct desugaring needs to be provided to the consumer.
  public DesugarGraphConsumer desugarGraphConsumer = null;

  public Consumer<List<ProguardConfigurationRule>> syntheticProguardRulesConsumer = null;

  public MapIdProvider mapIdProvider = null;
  public SourceFileProvider sourceFileProvider = null;

  /** A set of dexitems we have reported missing to dedupe warnings. */
  private final Set<DexItem> reportedMissingForDesugaring = SetUtils.newConcurrentHashSet();

  private final Set<DexItem> invalidLibraryClasses = SetUtils.newConcurrentHashSet();

  public RuntimeException errorMissingNestHost(DexClass clazz) {
    throw reporter.fatalError(
        new MissingNestHostNestDesugarDiagnostic(
            clazz.getOrigin(), Position.UNKNOWN, messageErrorMissingNestHost(clazz)));
  }

  private static String messageErrorMissingNestHost(DexClass compiledClass) {
    String nestHostName = compiledClass.getNestHost().getName();
    return "Class "
        + compiledClass.type.getName()
        + " requires its nest host "
        + nestHostName
        + " to be on program or class path.";
  }

  public RuntimeException fatalErrorMissingNestMember(Nest nest) {
    throw reporter.fatalError(createIncompleteNestNestDesugarDiagnosic(nest));
  }

  public void errorMissingNestMember(Nest nest) {
    reporter.error(createIncompleteNestNestDesugarDiagnosic(nest));
  }

  public IncompleteNestNestDesugarDiagnosic createIncompleteNestNestDesugarDiagnosic(Nest nest) {
    return new IncompleteNestNestDesugarDiagnosic(
        nest.getHostClass().getOrigin(), Position.UNKNOWN, messageErrorIncompleteNest(nest));
  }

  private static String messageErrorIncompleteNest(Nest nest) {
    List<DexProgramClass> programClassesFromNest = new ArrayList<>();
    List<DexClasspathClass> classpathClassesFromNest = new ArrayList<>();
    List<DexLibraryClass> libraryClassesFromNest = new ArrayList<>();
    nest.getHostClass()
        .accept(
            programClassesFromNest::add,
            classpathClassesFromNest::add,
            libraryClassesFromNest::add);
    for (DexClass memberClass : nest.getMembers()) {
      memberClass.accept(
          programClassesFromNest::add, classpathClassesFromNest::add, libraryClassesFromNest::add);
    }
    StringBuilder stringBuilder =
        new StringBuilder("Compilation of classes ")
            .append(StringUtils.join(", ", programClassesFromNest, DexClass::getTypeName))
            .append(" requires its nest mates ");
    if (nest.hasMissingMembers()) {
      stringBuilder
          .append(StringUtils.join(", ", nest.getMissingMembers(), DexType::getTypeName))
          .append(" (unavailable) ");
    }
    if (!libraryClassesFromNest.isEmpty()) {
      stringBuilder
          .append(StringUtils.join(", ", libraryClassesFromNest, DexClass::getTypeName))
          .append(" (on library path) ");
    }
    stringBuilder.append("to be on program or class path.");
    if (!classpathClassesFromNest.isEmpty()) {
      stringBuilder
          .append("(Classes ")
          .append(StringUtils.join(", ", classpathClassesFromNest, DexClass::getTypeName))
          .append(" from the same nest are on class path).");
    }
    return stringBuilder.toString();
  }

  public void warningMissingTypeForDesugar(
      Origin origin, Position position, DexType missingType, DexMethod context) {
    if (reportedMissingForDesugaring.add(missingType)) {
      reporter.warning(
          new InterfaceDesugarMissingTypeDiagnostic(
              origin,
              position,
              Reference.classFromDescriptor(missingType.toDescriptorString()),
              Reference.classFromDescriptor(context.holder.toDescriptorString()),
              null));
    }
  }

  @SuppressWarnings("ReferenceEquality")
  public void warningMissingInterfaceForDesugar(
      DexClass classToDesugar, DexClass implementing, DexType missing) {
    if (reportedMissingForDesugaring.add(missing)) {
      reporter.warning(
          new InterfaceDesugarMissingTypeDiagnostic(
              classToDesugar.getOrigin(),
              Position.UNKNOWN,
              Reference.classFromDescriptor(missing.toDescriptorString()),
              Reference.classFromDescriptor(classToDesugar.getType().toDescriptorString()),
              classToDesugar == implementing
                  ? null
                  : Reference.classFromDescriptor(implementing.getType().toDescriptorString())));
    }
  }

  public void warningInvalidLibrarySuperclassForDesugar(
      Origin origin,
      DexType libraryType,
      DexType invalidSuperType,
      String message,
      Set<DexMethod> retarget) {
    if (invalidLibraryClasses.add(invalidSuperType)) {
      reporter.warning(
          new InvalidLibrarySuperclassDiagnostic(
              origin,
              Reference.classFromDescriptor(libraryType.toDescriptorString()),
              Reference.classFromDescriptor(invalidSuperType.toDescriptorString()),
              message,
              Lists.newArrayList(
                  Iterables.transform(retarget, method -> method.asMethodReference()))));
    }
  }

  public void warningMissingEnclosingMember(DexType clazz, Origin origin, CfVersion version) {
    TypeVersionPair pair = new TypeVersionPair(version, clazz);
    synchronized (missingEnclosingMembers) {
      missingEnclosingMembers.computeIfAbsent(origin, k -> new ArrayList<>()).add(pair);
    }
  }

  public void warningInvalidParameterAnnotations(
      DexMethod method, Origin origin, int expected, int actual) {
    InvalidParameterAnnotationInfo info =
        new InvalidParameterAnnotationInfo(method, expected, actual);
    synchronized (warningInvalidParameterAnnotations) {
      warningInvalidParameterAnnotations.computeIfAbsent(origin, k -> new ArrayList<>()).add(info);
    }
  }

  public void warningInvalidDebugInfo(ProgramMethod method, InvalidDebugInfoException e) {
    if (invalidDebugInfoFatal) {
      throw new CompilationError("Fatal warning: Invalid debug info", e);
    }
    synchronized (warningInvalidDebugInfo) {
      warningInvalidDebugInfo
          .computeIfAbsent(method.getOrigin(), k -> new ArrayList<>())
          .add(new Pair<>(method, e.getMessage()));
    }
  }

  public boolean printWarnings() {
    boolean printed = false;
    boolean printOutdatedToolchain = false;
    if (warningInvalidParameterAnnotations.size() > 0) {
      // TODO(b/67626202): Add a regression test with a program that hits this issue.
      reporter.info(
          new StringDiagnostic(
              "Invalid parameter counts in MethodParameter attributes. "
                  + "This is likely due to Proguard having removed a parameter."));
      for (Origin origin : new TreeSet<>(warningInvalidParameterAnnotations.keySet())) {
        StringBuilder builder =
            new StringBuilder("Methods with invalid MethodParameter attributes:");
        for (InvalidParameterAnnotationInfo info : warningInvalidParameterAnnotations.get(origin)) {
          builder
              .append("\n  ")
              .append(info.method)
              .append(" expected count: ")
              .append(info.expectedParameterCount)
              .append(" actual count: ")
              .append(info.actualParameterCount);
        }
        reporter.info(new StringDiagnostic(builder.toString(), origin));
      }
      printed = true;
    }
    if (warningInvalidDebugInfo.size() > 0) {
      int count = 0;
      for (List<Pair<ProgramMethod, String>> methods : warningInvalidDebugInfo.values()) {
        count += methods.size();
      }
      reporter.info(
          new StringDiagnostic(
              "Stripped invalid locals information from "
                  + count
                  + (count == 1 ? " method." : " methods.")));
      for (Origin origin : new TreeSet<>(warningInvalidDebugInfo.keySet())) {
        StringBuilder builder = new StringBuilder("Methods with invalid locals information:");
        for (Pair<ProgramMethod, String> method : warningInvalidDebugInfo.get(origin)) {
          builder.append("\n  ").append(method.getFirst().toSourceString());
          builder.append("\n  ").append(method.getSecond());
        }
        reporter.info(new StringDiagnostic(builder.toString(), origin));
      }
      printed = true;
      printOutdatedToolchain = true;
    }
    if (missingEnclosingMembers.size() > 0) {
      reporter.info(
          new StringDiagnostic(
              "InnerClasses attribute has entries missing a corresponding "
                  + "EnclosingMethod attribute. "
                  + "Such InnerClasses attribute entries are ignored."));
      for (Origin origin : new TreeSet<>(missingEnclosingMembers.keySet())) {
        StringBuilder builder = new StringBuilder("Classes with missing EnclosingMethod: ");
        boolean first = true;
        for (TypeVersionPair pair : missingEnclosingMembers.get(origin)) {
          if (first) {
            first = false;
          } else {
            builder.append(", ");
          }
          builder.append(pair.type);
          printOutdatedToolchain |= pair.version.isLessThan(CfVersion.V1_5);
        }
        reporter.info(new StringDiagnostic(builder.toString(), origin));
      }
      printed = true;
    }
    if (printOutdatedToolchain) {
      reporter.info(
          new StringDiagnostic(
              "Some warnings are typically a sign of using an outdated Java toolchain."
                  + " To fix, recompile the source with an updated toolchain."));
    }
    return printed;
  }

  public enum PackageObfuscationMode {
    // Default.
    DEFAULT,
    // No package obfuscation.
    NONE,
    // Strategy based on ordinary package obfuscation when no package-obfuscation mode is specified
    // by the users. In practice this falls back to FLATTEN but with keeping package-names.
    MINIFICATION,
    // Repackaging all classes into the single user-given (or top-level) package.
    REPACKAGE,
    // Repackaging all packages into the single user-given (or top-level) package.
    FLATTEN;

    public boolean isDefault() {
      return this == DEFAULT;
    }

    public boolean isNone() {
      return this == NONE;
    }

    public boolean isFlattenPackageHierarchy() {
      return this == FLATTEN;
    }

    public boolean isRepackageClasses() {
      return this == REPACKAGE || isDefault();
    }

    public boolean isMinification() {
      return this == MINIFICATION;
    }

    public boolean isSome() {
      return !isNone();
    }
  }

  public static class OutlineOptions {
    public boolean enabled = true;
    public int minSize = 3;
    public int maxSize = 99;
    public int threshold = 20;
    public int maxNumberOfInstructionsToBeConsidered = 100;
  }

  // Temporary desugar specific options to make progress on b/147485959
  // All options should be including bugs to either fix the underlying issue or extend the api.
  public static class DesugarSpecificOptions {
    // Flag to control the representation of stateless lambdas.
    // See b/222081665 for context.
    public boolean createSingletonsForStatelessLambdas =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.createSingletonsForStatelessLambdas", false);
    // b/172508621
    public boolean sortMethodsOnCfOutput =
        System.getProperty("com.android.tools.r8.sortMethodsOnCfWriting") != null;
    // Desugaring is not fully idempotent. With this option turned on all desugared input is
    // allowed, and if it is detected that the desugared input cannot be reprocessed, that input
    // will be passed-through without the problematic rewritings applied.
    public boolean allowAllDesugaredInput =
        System.getProperty("com.android.tools.r8.allowAllDesugaredInput") != null;
    // See b/191469661 for why this is here.
    public boolean noCfMarkerForDesugaredCode =
        System.getProperty("com.android.tools.r8.noCfMarkerForDesugaredCode") != null;
    public boolean enableVerboseSyntheticNames = false;
  }

  public class RewriteArrayOptions {
    // Arbitrary limit of number of inputs to new-filled-array/range.
    // The technical limit is 255 (Constants.U8BIT_MAX).
    public int minSizeForFilledNewArray = 1;
    public int maxSizeForFilledNewArrayOfInts = 200;
    public int maxSizeForFilledNewArrayOfIntsWhenNewArrayFilledDataApplicable = 5;
    public int maxSizeForFilledNewArrayOfReferences = 200;
    // All DEX aput instructions takes an 8-bit wide register value for the source.
    public int maxMaterializingConstants = Constants.U8BIT_MAX - 16;

    // Arbitrary limits of number of inputs to fill-array-data.
    public int minSizeForFilledArrayData = 2;
    public int maxSizeForFilledArrayData = 8 * 1024;

    // Check the most relaxed size range allowed.
    public boolean isPotentialSize(int size) {
      return minSizeForFilledNewArray <= size && size <= maxSizeForFilledArrayData;
    }

    // Dalvik x86-atom backend had a bug that made it crash on filled-new-array instructions for
    // arrays of objects. This is unfortunate, since this never hits arm devices, but we have
    // to disallow filled-new-array of objects for dalvik until kitkat. The buggy code was
    // removed during the jelly-bean release cycle and is not there from kitkat.
    //
    // Buggy code that accidentally call code that only works on primitives arrays.
    //
    // https://android.googlesource.com/platform/dalvik/+/ics-mr0/vm/mterp/out/InterpAsm-x86-atom.S#25106
    public boolean canUseFilledNewArrayOfStrings() {
      assert isGeneratingDex();
      return hasFeaturePresentFrom(AndroidApiLevel.K);
    }

    // When adding support for emitting new-filled-array for non-String types, ART 6.0.1 had issues.
    // https://ci.chromium.org/ui/p/r8/builders/ci/linux-android-6.0.1/6507/overview
    // It somehow had a new-array-filled return null.
    public boolean canUseFilledNewArrayOfNonStringObjects() {
      assert isGeneratingDex();
      return hasFeaturePresentFrom(AndroidApiLevel.N);
    }

    // When adding support for emitting filled-new-array for sub-types, ART 13 (Api-level 33) had
    // issues. See b/283715197.
    public boolean canHaveSubTypesInFilledNewArrayBug() {
      assert isGeneratingDex();
      return canHaveBugPresentUntilInclusive(AndroidApiLevel.U);
    }

    // Dalvik doesn't handle new-filled-array with arrays as values. It fails with:
    // W(629880) VFY: [Ljava/lang/Integer; is not instance of Ljava/lang/Integer;  (dalvikvm)
    public boolean canUseFilledNewArrayOfArrays() {
      assert isGeneratingDex();
      return hasFeaturePresentFrom(AndroidApiLevel.L);
    }
  }

  public class CallSiteOptimizationOptions {

    private boolean enabled = true;
    // Unsound optimization for Composable argument removal. Do not enable except for running
    // experiments.
    private boolean enableComposableArgumentRemoval =
        SystemPropertyUtils.parseSystemPropertyForDevelopmentOrDefault(
            "com.android.tools.r8.enableComposableArgumentRemoval", false);
    private boolean enableMethodStaticizing = true;

    private boolean forceSyntheticsForInstanceInitializers = false;

    public void disableOptimization() {
      enabled = false;
    }

    public int getMaxInFlowSize() {
      return 10;
    }

    public boolean isEnabled() {
      if (!isOptimizing() || !isShrinking()) {
        return false;
      }
      return enabled;
    }

    public boolean isComposableArgumentRemovalEnabled() {
      return enableComposableArgumentRemoval;
    }

    public boolean isForceSyntheticsForInstanceInitializersEnabled() {
      return forceSyntheticsForInstanceInitializers;
    }

    public boolean isMethodStaticizingEnabled() {
      return enableMethodStaticizing;
    }

    public CallSiteOptimizationOptions setEnabled(boolean enabled) {
      if (enabled) {
        assert isEnabled();
      } else {
        disableOptimization();
      }
      return this;
    }

    public CallSiteOptimizationOptions setForceSyntheticsForInstanceInitializers(
        boolean forceSyntheticsForInstanceInitializers) {
      this.forceSyntheticsForInstanceInitializers = forceSyntheticsForInstanceInitializers;
      return this;
    }

    public CallSiteOptimizationOptions setEnableMethodStaticizing(boolean enableMethodStaticizing) {
      this.enableMethodStaticizing = enableMethodStaticizing;
      return this;
    }
  }

  public static class CfCodeAnalysisOptions {

    private boolean allowUnreachableCfBlocks = true;
    private boolean enableUnverifiableCodeReporting = false;

    public boolean isUnverifiableCodeReportingEnabled() {
      return enableUnverifiableCodeReporting;
    }

    public boolean isUnreachableCfBlocksAllowed() {
      return allowUnreachableCfBlocks;
    }

    public CfCodeAnalysisOptions setAllowUnreachableCfBlocks(boolean allowUnreachableCfBlocks) {
      this.allowUnreachableCfBlocks = allowUnreachableCfBlocks;
      return this;
    }

    public CfCodeAnalysisOptions setEnableUnverifiableCodeReporting(
        boolean enableUnverifiableCodeReporting) {
      this.enableUnverifiableCodeReporting = enableUnverifiableCodeReporting;
      return this;
    }
  }

  public class ClassInlinerOptions {

    public int classInliningInstructionAllowance = -1;

    public int getClassInliningInstructionAllowance() {
      if (classInliningInstructionAllowance >= 0) {
        return classInliningInstructionAllowance;
      }
      if (isGeneratingClassFiles()) {
        return 50;
      }
      assert isGeneratingDex();
      return 65;
    }
  }

  public interface ApplyInliningToInlineePredicate {

    boolean test(AppView<?> appView, ProgramMethod method, int inliningDepth);
  }

  public static class InlinerOptions {

    public boolean enableConstructorInlining = true;
    public boolean enableConstructorInliningWithFinalFields =
        parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableConstructorInliningWithFinalFields", true);
    public boolean enableConstructorInliningWithFinalFieldsPreAndroidT =
        parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableConstructorInliningWithFinalFieldsPreAndroidT", false);
    public boolean skipStoreStoreFenceInConstructorInlining =
        parseSystemPropertyOrDefault(
            "com.android.tools.r8.skipStoreStoreFenceInConstructorInlining", false);

    public boolean enableInlining =
        !parseSystemPropertyForDevelopmentOrDefault("com.android.tools.r8.disableinlining", false);

    // This defines the limit of instructions in the inlinee
    public int simpleInliningInstructionLimit =
        parseSystemPropertyForDevelopmentOrDefault(
            "com.android.tools.r8.inliningInstructionLimit", -1);

    public boolean enableSimpleInliningInstructionLimitIncrement = true;

    public int[] multiCallerInliningInstructionLimits =
        new int[] {Integer.MAX_VALUE, 32, 18, 14, 12, 10, 9, 8, 8, 7, 7, 6};

    // This defines how many instructions of inlinees we can inlinee overall.
    public int inliningInstructionAllowance = 1500;

    // Maximum number of distinct values in a method that may be used in a monitor-enter
    // instruction.
    public int inliningMonitorEnterValuesAllowance = 4;

    // Maximum number of control flow resolution blocks that setup the register state before
    // the actual catch handler allowed when inlining. Threshold found empirically by testing on
    // GMS Core.
    public int inliningControlFlowResolutionBlocksThreshold = 15;

    public boolean enableInliningOfInvokesWithClassInitializationSideEffects = true;
    public boolean enableInliningOfInvokesWithNullableReceivers = true;
    public boolean disableInliningOfLibraryMethodOverrides = true;

    public ApplyInliningToInlineePredicate applyInliningToInlineePredicateForTesting = null;

    private final InternalOptions options;

    public InlinerOptions(InternalOptions options) {
      this.options = options;
    }

    public boolean isEnabled() {
      // Note that this is deliberately enabled in release mode even when optimizations and
      // shrinking are disabled, since we still allow inlining of javac synthetic lambda methods
      // into their R8 generated accessor methods.
      return enableInlining && !options.debug;
    }

    public static void disableInlining(InternalOptions options) {
      options.inlinerOptions().enableInlining = false;
    }

    public static void setOnlyForceInlining(InternalOptions options) {
      options.testing.validInliningReasons = ImmutableSet.of();
    }

    public int getSimpleInliningInstructionLimit() {
      // If a custom simple inlining instruction limit is set, then use that.
      if (simpleInliningInstructionLimit >= 0) {
        return simpleInliningInstructionLimit;
      }
      if (options.isGeneratingDex()) {
        return 7;
      }
      return 5;
    }

    public boolean isConstructorInliningEnabled() {
      return enableConstructorInlining;
    }

    public void setEnableConstructorInlining(boolean enableConstructorInlining) {
      this.enableConstructorInlining = enableConstructorInlining;
    }

    public boolean shouldApplyInliningToInlinee(
        AppView<?> appView, ProgramMethod inlinee, int inliningDepth) {
      if (applyInliningToInlineePredicateForTesting != null) {
        return applyInliningToInlineePredicateForTesting.test(appView, inlinee, inliningDepth);
      }
      if (options.protoShrinking().shouldApplyInliningToInlinee(appView, inlinee, inliningDepth)) {
        return true;
      }
      return false;
    }
  }

  public class HorizontalClassMergerOptions {

    private OptionalBool disable =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.disableHorizontalClassMerging", OptionalBool.UNKNOWN);
    private boolean enableClassInitializerDeadlockDetection = true;
    private boolean enableInterfaceMerging =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableHorizontalInterfaceMerging", false);
    private boolean enableRuntimeTypeCheckMerging =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableHorizontalClassMergingOfRuntimeTypeChecks", true);
    private boolean enableSameFilePolicy =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableSameFilePolicy", false);
    private boolean enableSyntheticMerging = true;

    // Used in tests to enable horizontal class merging when compiling to class files.
    public void enableForTesting() {
      if (disable.isUnknown()) {
        disable = OptionalBool.FALSE;
      }
    }

    public void disableForTesting() {
      disable = OptionalBool.TRUE;
    }

    public void disableSyntheticMergingForTesting() {
      enableSyntheticMerging = false;
    }

    public int getMaxClassGroupSizeInR8() {
      return 30;
    }

    public int getMaxClassGroupSizeInD8() {
      return 100;
    }

    public int getMaxInterfaceGroupSize() {
      return 100;
    }

    public boolean isClassInitializerDeadlockDetectionEnabled() {
      return enableClassInitializerDeadlockDetection;
    }

    public boolean isEnabled(WholeProgramOptimizations wholeProgramOptimizations) {
      if (disable.isTrue() || debug || intermediate) {
        return false;
      }
      // Disable horizontal class merging when compiling to class files, unless it has been
      // explicitly enabled or disabled.
      if (isGeneratingClassFiles() && disable.isUnknown()) {
        return false;
      }
      if (wholeProgramOptimizations.isOn()) {
        if (!isOptimizing() || !isShrinking()) {
          return false;
        }
      }
      return true;
    }

    public boolean isRuntimeTypeCheckMergingEnabled() {
      return enableRuntimeTypeCheckMerging;
    }

    public boolean isSameFilePolicyEnabled() {
      return enableSameFilePolicy;
    }

    public boolean isSyntheticMergingEnabled() {
      return enableSyntheticMerging;
    }

    public boolean isInterfaceMergingEnabled() {
      return enableInterfaceMerging;
    }

    public boolean isRestrictedToSynthetics(AppView<?> appView) {
      return !appView.enableWholeProgramOptimizations() || !isOptimizing() || !isShrinking();
    }

    public void setEnableClassInitializerDeadlockDetection() {
      enableClassInitializerDeadlockDetection = true;
    }

    public void setEnableInterfaceMerging() {
      enableInterfaceMerging = true;
    }

    public void setEnableInterfaceMerging(boolean enableInterfaceMerging) {
      this.enableInterfaceMerging = enableInterfaceMerging;
    }

    public void setEnableRuntimeTypeCheckMerging(boolean enableRuntimeTypeCheckMerging) {
      this.enableRuntimeTypeCheckMerging = enableRuntimeTypeCheckMerging;
    }

    public void setEnableSameFilePolicy(boolean enableSameFilePolicy) {
      this.enableSameFilePolicy = enableSameFilePolicy;
    }
  }

  public static class OpenClosedInterfacesOptions {

    public interface OpenInterfaceWitnessSuppression {

      boolean isSuppressed(
          AppView<? extends AppInfoWithClassHierarchy> appView,
          TypeElement valueType,
          DexClass openInterface);
    }

    // Allow open interfaces by default. This is set to false in testing.
    private boolean allowOpenInterfaces = true;

    // When open interfaces are not allowed, compilation fails with an assertion error unless each
    // open interface witness is expected according to some suppression.
    private List<OpenInterfaceWitnessSuppression> suppressions = new ArrayList<>();

    public void disallowOpenInterfaces() {
      allowOpenInterfaces = false;
    }

    public OpenClosedInterfacesOptions suppressSingleOpenInterface(ClassReference classReference) {
      assert !allowOpenInterfaces;
      suppressions.add(
          (appView, valueType, openInterface) ->
              openInterface.getTypeName().equals(classReference.getTypeName()));
      return this;
    }

    public void suppressAllOpenInterfaces() {
      assert !allowOpenInterfaces;
      suppressions.add((appView, valueType, openInterface) -> true);
    }

    public void suppressAllOpenInterfacesDueToMissingClasses() {
      assert !allowOpenInterfaces;
      suppressions.add(
          (appView, valueType, openInterface) -> valueType.isBasedOnMissingClass(appView));
    }

    public void suppressArrayAssignmentsToJavaLangSerializable() {
      assert !allowOpenInterfaces;
      suppressions.add(
          (appView, valueType, openInterface) ->
              valueType.isArrayType()
                  && openInterface.getTypeName().equals("java.io.Serializable"));
    }

    public void suppressZipFileAssignmentsToJavaLangAutoCloseable() {
      assert !allowOpenInterfaces;
      suppressions.add(
          (appView, valueType, openInterface) ->
              valueType.isClassType()
                  && valueType
                      .asClassType()
                      .getClassType()
                      .getTypeName()
                      .equals("java.util.zip.ZipFile")
                  && openInterface.getTypeName().equals("java.lang.AutoCloseable"));
    }

    public boolean isOpenInterfacesAllowed() {
      return allowOpenInterfaces;
    }

    public boolean hasSuppressions() {
      return !suppressions.isEmpty();
    }

    public boolean isSuppressed(
        AppView<? extends AppInfoWithClassHierarchy> appView,
        TypeElement valueType,
        DexClass openInterface) {
      return allowOpenInterfaces
          || suppressions.stream()
              .anyMatch(suppression -> suppression.isSuppressed(appView, valueType, openInterface));
    }
  }

  public static class MappingComposeOptions {
    public boolean enableExperimentalMappingComposition = false;

    public boolean allowEmptyMappedRanges =
        parseSystemPropertyForDevelopmentOrDefault(
            "com.android.tools.r8.allowemptymappedranges", false);

    // TODO(b/247136434): Disable for internal builds.
    public boolean allowNonExistingOriginalRanges = true;
    public Consumer<ClassNameMapper> generatedClassNameMapperConsumer = null;
  }

  public static class ProtoShrinkingOptions {

    public boolean enableGeneratedExtensionRegistryShrinking = false;
    public boolean enableGeneratedMessageLiteShrinking = false;
    public boolean enableGeneratedMessageLiteBuilderShrinking = false;
    public boolean traverseOneOfAndRepeatedProtoFields = false;
    public boolean enableEnumLiteProtoShrinking = false;
    // Breaks the Chrome build if this is not enabled because of MethodToInvoke switchMaps.
    // See b/174530756 for more details.
    public boolean enableProtoEnumSwitchMapShrinking = true;
    public boolean enableLargeProtoEnumRewriting = false;
    // Removes the protoc generated debug toString() from EnumLite enums and makes the enum unboxer
    // implement toString() on these enums using the int value field instead of the constant name.
    public boolean enableProtoEnumOptimization =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableProtoEnumOptimization", false);

    public void disable() {
      enableGeneratedExtensionRegistryShrinking = false;
      enableGeneratedMessageLiteShrinking = false;
      enableGeneratedMessageLiteBuilderShrinking = false;
      traverseOneOfAndRepeatedProtoFields = false;
      enableEnumLiteProtoShrinking = false;
      enableProtoEnumOptimization = false;
    }

    public boolean enableRemoveProtoEnumSwitchMap() {
      return isProtoShrinkingEnabled() && enableProtoEnumSwitchMapShrinking;
    }

    public boolean isProtoShrinkingEnabled() {
      return enableGeneratedExtensionRegistryShrinking
          || enableGeneratedMessageLiteShrinking
          || enableGeneratedMessageLiteBuilderShrinking
          || enableEnumLiteProtoShrinking;
    }

    @SuppressWarnings("ReferenceEquality")
    public boolean isEnumLiteProtoShrinkingEnabled() {
      return enableEnumLiteProtoShrinking;
    }

    public boolean isProtoEnumOptimizationEnabled() {
      return isEnumLiteProtoShrinkingEnabled() && enableProtoEnumOptimization;
    }

    public boolean isLargeProtoEnumRewritingEnabled() {
      return enableLargeProtoEnumRewriting;
    }

    @SuppressWarnings("ReferenceEquality")
    public boolean shouldApplyInliningToInlinee(
        AppView<?> appView, ProgramMethod inlinee, int inliningDepth) {
      if (isProtoShrinkingEnabled()) {
        if (appView.protoShrinker().getProtoReferences().isDynamicMethodBridge(inlinee)) {
          return true;
        }
        if (inliningDepth <= 1) {
          ProtoReferences protoReferences = appView.protoShrinker().getProtoReferences();
          if (inlinee.getHolderType() == protoReferences.generatedMessageLiteType) {
            return true;
          }
          if (inlinee.getHolder().getSuperType() == protoReferences.generatedMessageLiteType) {
            return true;
          }
        }
      }
      return false;
    }
  }

  public static class TestingOptions {

    public boolean backportArraysEquals =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.backportArraysEquals", false);

    public int classToDexDistributionRefinementPasses =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.dex.refinementpasses", 5);
    public int classToDexDistributionRefinementLegRoomPercentage =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.dex.refinementlegroom", 0);
    public boolean enableClassToDexDistributionRefinementInDebugMode =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.dex.refinementInDebug", false);
    public boolean enableCodeItemSizePerReferenceLayout =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableCodeItemSizePerReferenceLayout", false);

    // TODO(b/569861570): Remove this flag when optimization has been enabled in Android Platform.
    public boolean enableAndWithDefiniteBitsOptimization =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableAndWithDefiniteBitsOptimization", true);
    // TODO(b/569874076): Remove this flag when optimization has been enabled in Android Platform.
    public boolean enableSimplifyNonBooleanCondition =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableSimplifyNonBooleanCondition", true);
    public boolean enableFreeExpiredRegistersBeforeInvokeRangeAllocation =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableFreeExpiredRegistersBeforeInvokeRangeAllocation", true);
    public boolean enableKnownBooleanShiftDiamondSimplification =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableKnownBooleanShiftDiamondSimplification", true);
    public boolean enableRemoveRedundantDebugPositionsInTrivialGotosCollapser =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableRemoveRedundantDebugPositionsInTrivialGotosCollapser",
            true);
    public boolean enableBranchDiamondInverter =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableBranchDiamondInverter", true);
    public boolean enable2AddrHintsForLogicalBinop =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enable2AddrHintsForLogicalBinop", false);
    public boolean enableHorizontalClassMergingWithDifferentFields =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableHorizontalClassMergingWithDifferentFields", true);
    public boolean enablePhiLiveIntervalsCoalescing =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enablePhiLiveIntervalsCoalescing", true);
    public boolean enableMoveCoalescing =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableMoveCoalescing", true);

    public boolean enableClassToDexDistributionRefinement(InternalOptions options) {
      if (options.debug && !enableClassToDexDistributionRefinementInDebugMode) {
        return false;
      }
      return classToDexDistributionRefinementPasses > 0;
    }

    public boolean enableClassToDexDistributionRefinement(
        InternalOptions options, VirtualFile virtualFile) {
      return enableClassToDexDistributionRefinement(options)
          && (options.canUseMultidex() || virtualFile.getId() != 0);
    }

    public TriConsumer<AppView<?>, DexProgramClass, IndexedItemCollection>
        collectIndexedItemsCallback;

    private NumberUnboxerOptions numberUnboxerOptions = new NumberUnboxerOptions();

    public NumberUnboxerOptions getNumberUnboxerOptions() {
      return numberUnboxerOptions;
    }

    public boolean enableEmbeddedKeepAnnotations =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableKeepAnnotations", false);
    public boolean roundtripThroughLir = false;

    public boolean canUseLir(AppView<?> appView) {
      return appView.enableWholeProgramOptimizations()
          || appView.options().partialSubCompilationConfiguration != null;
    }

    // As part of integrating LIR the compiler is split in three phases: pre, supported, and post.
    // Any attempt at building IR must have conversion options consistent with the active phase.
    private enum LirPhase {
      PRE,
      SUPPORTED,
      POST
    }

    private LirPhase currentPhase = LirPhase.PRE;

    public void enterLirSupportedPhase() {
      assert isPreLirPhase();
      currentPhase = LirPhase.SUPPORTED;
    }

    public void exitLirSupportedPhase() {
      assert isSupportedLirPhase();
      currentPhase = LirPhase.POST;
    }

    public boolean isPreLirPhase() {
      return currentPhase == LirPhase.PRE;
    }

    public boolean isSupportedLirPhase() {
      return currentPhase == LirPhase.SUPPORTED;
    }

    public boolean isPostLirPhase() {
      return currentPhase == LirPhase.POST;
    }

    public boolean neverReuseCfLocalRegisters = false;
    public boolean checkReceiverAlwaysNullInCallSiteOptimization = true;
    public boolean forceInlineApiConversions = false;
    public boolean ignoreValueNumbering = false;
    private boolean hasReadCheckDeterminism = false;
    private DeterminismChecker determinismChecker = null;
    public boolean usePcEncodingInCfForTesting = false;
    public boolean dexVersion40FromApiLevel30 =
        System.getProperty("com.android.tools.r8.dexVersion40ForApiLevel30") != null;
    public boolean enableDexVersion35UpToApi30 =
        System.getProperty("com.android.tools.r8.enableDexVersion35UpToApi30") != null;
    public boolean forceDexContainerFormat =
        System.getProperty("com.android.tools.r8.dexContainerExperiment") != null;
    public boolean enableDexConstString20 =
        System.getProperty("com.android.tools.r8.enableDexConstString20") != null;

    public boolean enableIntLongArithmeticRewriter = true;

    public boolean forceInvokeRangeForInvokeCustom = false;

    public boolean forceEnqueuerFullProcessingDesugaring = false;

    public boolean forceThrowInConvert =
        System.getProperty("com.android.tools.r8.testing.forceThrowInConvert") != null;

    private DeterminismChecker getDeterminismChecker() {
      // Lazily read the env-var so that it can be set after options init.
      if (determinismChecker == null && !hasReadCheckDeterminism) {
        hasReadCheckDeterminism = true;
        String dir = System.getProperty("com.android.tools.r8.checkdeterminism");
        if (dir != null) {
          setDeterminismChecker(DeterminismChecker.createWithFileBacking(Paths.get(dir)));
        }
      }
      return determinismChecker;
    }

    public void setDeterminismChecker(DeterminismChecker checker) {
      determinismChecker = checker;
    }

    public void checkDeterminism(AppView<?> appView) {
      DeterminismChecker determinismChecker = getDeterminismChecker();
      if (determinismChecker != null) {
        determinismChecker.check(appView);
      }
    }

    public <E extends Exception> void checkDeterminism(
        ThrowingConsumer<DeterminismChecker, E> consumer) {
      DeterminismChecker determinismChecker = getDeterminismChecker();
      if (determinismChecker != null) {
        consumer.acceptWithRuntimeException(determinismChecker);
      }
    }

    public static final int NO_LIMIT = -1;

    public ArgumentPropagatorEventConsumer argumentPropagatorEventConsumer =
        ArgumentPropagatorEventConsumer.emptyConsumer();

    public Predicate<DexProgramClass> isEligibleForBridgeHoisting = Predicates.alwaysTrue();

    // Force writing the specified bytes as the DEX version content.
    public byte[] forceDexVersionBytes = null;

    public IROrdering irOrdering =
        AssertionUtils.assertionsEnabled() && !InternalOptions.DETERMINISTIC_DEBUGGING
            ? NondeterministicIROrdering.getInstance()
            : IdentityIROrdering.getInstance();

    public BiFunction<MixedSectionLayoutStrategy, VirtualFile, MixedSectionLayoutStrategy>
        mixedSectionLayoutStrategyInspector = (strategy, virtualFile) -> strategy;

    public void setMixedSectionLayoutStrategyInspector(
        BiFunction<MixedSectionLayoutStrategy, VirtualFile, MixedSectionLayoutStrategy>
            mixedSectionLayoutStrategyInspector) {
      this.mixedSectionLayoutStrategyInspector = mixedSectionLayoutStrategyInspector;
    }

    public TriConsumer<AppInfoWithLiveness, Mode, Timing> enqueuerInspector = null;

    public Consumer<String> processingContextsConsumer = null;

    public BiConsumer<AppView<?>, HorizontallyMergedClasses> horizontallyMergedClassesConsumer =
        ConsumerUtils.emptyBiConsumer();
    public BiConsumer<AppView<?>, MergedClassesProvenance> mergedClassesProvenanceConsumer =
        ConsumerUtils.emptyBiConsumer();
    public Function<List<Policy>, List<Policy>> horizontalClassMergingPolicyRewriter =
        Function.identity();
    public TriFunction<AppView<?>, Iterable<DexProgramClass>, DexProgramClass, DexProgramClass>
        horizontalClassMergingTarget = (appView, candidates, target) -> target;

    public TriConsumer<AppView<?>, Set<DexMethod>, Set<DexMethod>> virtualMethodHoisterConsumer =
        null;

    public BiConsumer<DexItemFactory, NamingLens> namingLensConsumer =
        ConsumerUtils.emptyBiConsumer();

    public BiConsumer<DexItemFactory, RepackagingLens> repackagingLensConsumer =
        ConsumerUtils.emptyBiConsumer();

    public QuadConsumer<SyntheticKind, Integer, DexType, DexReference> syntheticItemsConsumer =
        null;

    public BiConsumer<DexItemFactory, EnumDataMap> unboxedEnumsConsumer =
        ConsumerUtils.emptyBiConsumer();

    public BiConsumer<DexItemFactory, VerticallyMergedClasses> verticallyMergedClassesConsumer =
        ConsumerUtils.emptyBiConsumer();

    public Consumer<Deque<ProgramMethodSet>> waveModifier = waves -> {};

    public Consumer<DebugRepresentation> debugRepresentationCallback = null;

    public Consumer<DexProgramClass> globalSyntheticCreatedCallback = null;

    /**
     * If this flag is enabled, we will also compute the set of possible targets for invoke-
     * interface and invoke-virtual instructions that target a library method, and add the
     * corresponding edges to the call graph.
     *
     * <p>Setting this flag leads to more call graph edges, which can be good for size (e.g., it
     * increases the likelihood that virtual methods have been processed by the time their call
     * sites are processed, which allows more inlining).
     *
     * <p>However, the set of possible targets for such invokes can be very large. As an example,
     * consider the instruction {@code invoke-virtual {v0, v1}, `void Object.equals(Object)`}).
     * Therefore, tracing such invokes comes at a considerable performance penalty.
     */
    public boolean addCallEdgesForLibraryInvokes = false;

    public boolean allowClassInliningOfSynthetics = true;
    public boolean allowAccessModificationInKeepRule =
        parseSystemPropertyOrDefault(
            "com.android.tools.r8.allowAccessModificationInKeepRule", false);
    public boolean allowCodeReplacementInKeepRule =
        parseSystemPropertyOrDefault("com.android.tools.r8.allowCodeReplacementInKeepRule", false);
    public boolean decoupleCodeReplacementFromOptimization =
        parseSystemPropertyOrDefault(
            "com.android.tools.r8.decoupleCodeReplacementFromOptimization",
            // Fallback to legacy property, used by Chrome.
            !parseSystemPropertyOrDefault("com.android.tools.r8.allowCodeReplacement", true));
    public boolean allowFinalModificationInKeepRule =
        parseSystemPropertyOrDefault("com.android.tools.r8.allowFinalModificationInKeepRule", true);
    public boolean decoupleFinalModificationFromOptimization =
        parseSystemPropertyOrDefault(
            "com.android.tools.r8.decoupleFinalModificationFromOptimization", false);
    public boolean allowConstructorMismatchInClassFiles =
        parseSystemPropertyOrDefault(
            "com.android.tools.r8.cf.verification.allowconstructormismatch", false);
    public boolean allowInjectedAnnotationMethods = false;
    public boolean allowInliningOfOutlines = true;
    public boolean allowInliningOfSynthetics = true;
    public boolean allowLibraryExtendsProgramInFullMode =
        parseSystemPropertyOrDefault(
            "com.android.tools.r8.allowLibraryExtendsProgramInFullMode", false);
    public boolean allowNullDynamicTypeInCodeScanner = true;
    public boolean allowTypeErrors =
        !Version.isDevelopmentVersion()
            || System.getProperty("com.android.tools.r8.allowTypeErrors") != null;
    public boolean allowInvokeErrors = false;
    public boolean allowUnnecessaryDontWarnWildcards = true;
    public boolean allowUnusedDontWarnRules = true;
    public boolean alwaysUsePessimisticRegisterAllocation = false;
    public boolean applyIfRulesToLibrary =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.applyIfRulesToLibrary", false);
    // When disabled, input synthetics will be treated as non-synthetic classes.
    // The primary use case of this is to make keep radius computation more robust in the presence
    // of input synthetics (e.g., avoid that keep radius cannot be computed due to errors such as
    // "Attempt at compiling intermediate artifact without its context").
    public boolean collectSyntheticInputs =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.collectSyntheticInputs", true);
    // TODO(b/374715251): Look into enabling this.
    public boolean enableUseLastLocalRegisterAsMoveExceptionRegister = false;
    public boolean enableKeepInfoCanonicalizer = true;
    public boolean enableBridgeHoistingToSharedSyntheticSuperclass = false;
    public boolean enableBridgeHoistingToSharedSyntheticSuperclassReturnSpecialization = true;
    public boolean enableCheckCastAndInstanceOfRemoval = true;
    public boolean disableEnqueuerDeferredTracingForWrittenReferenceFields =
        System.getProperty("com.android.tools.r8.disableEnqueuerDeferredTracing") != null;
    public boolean enableInvokeSuperToInvokeVirtualRewriting = true;
    public boolean enableLegacyClassDefOrdering =
        System.getProperty("com.android.tools.r8.enableLegacyClassDefOrdering") != null;
    public boolean enableMapIdInSourceFile =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableMapIdInSourceFile", true);
    public boolean enableMemberRebindingAnalysis = true;
    public boolean enableMultiANewArrayDesugaringForClassFiles = false;
    public boolean enableRepackagingByDefaultForCf = false;
    public boolean enableStrictFrameVerification = false;
    public boolean enableSyntheticSharing = true;
    public boolean enableSwitchToIfRewriting = true;
    public boolean enableEnumUnboxingDebugLogs =
        System.getProperty("com.android.tools.r8.enableEnumUnboxingDebugLogs") != null;
    public boolean enableAtomicFieldUpdaterLogs =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableAtomicFieldUpdaterExtenderLogs", false);
    public boolean enableLoopBackEdgeCanonicalizer =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.loopbackedgecanonicalizer", true);
    public boolean enableVerticalClassMergerLensAssertion = false;
    public boolean forceRedundantConstNumberRemoval = false;
    public boolean forceSplitReturnRewriter = false;
    public boolean invertConditionals = false;
    public boolean placeExceptionalBlocksLast = false;
    public boolean forceJumboStringProcessing = false;
    // TODO(b/559469137): Remove this flag after landing in all release channels.
    public boolean enableShareDebugInfoForDifferentParameterSizes =
        SystemPropertyUtils.parseSystemPropertyOrDefault(
            "com.android.tools.r8.enableShareDebugInfoForDifferentParameterSizes", true);

    public boolean enableShareDebugInfoForDifferentParameterSizes(InternalOptions options) {
      return enableShareDebugInfoForDifferentParameterSizes
          && !options.canHaveDebugInfoParameterIteratorBug();
    }

    public boolean forcePcBasedEncoding = false;
    public boolean forcePruneMetaInfManifestMf = false;
    public int pcBasedDebugEncodingOverheadThreshold =
        System.getProperty("com.android.tools.r8.pc2pcOverheadThreshold") != null
            ? Integer.parseInt(System.getProperty("com.android.tools.r8.pc2pcOverheadThreshold"))
            : 200000;

    public int getPcBasedDebugEncodingOverheadThreshold(InternalOptions options) {
      return options.canHaveSharedDebugInfoExplosion() ? pcBasedDebugEncodingOverheadThreshold : -1;
    }

    public Set<Inliner.Reason> validInliningReasons = null;
    public boolean noLocalsTableOnInput = false;
    public boolean forceNameReflectionOptimization = false;
    public boolean enableNarrowAndWideningingChecksInD8 = false;
    public BiConsumer<IRCode, AppView<?>> irModifier = null;
    public Consumer<IRCode> inlineeIrModifier = null;
    public int basicBlockMuncherIterationLimit = NO_LIMIT;
    public boolean dontReportFailingCheckDiscarded =
        System.getProperty("com.android.tools.r8.testing.dontReportFailingCheckDiscarded") != null;
    public boolean disableRecordApplicationReaderMap = false;
    public boolean trackDesugaredApiConversions = false;
    public boolean allowStaticInterfaceMethodsForPreNApiLevel = false;
    public int verificationSizeLimitInBytesOverride = -1;
    public boolean forceIRForCfToCfDesugar =
        System.getProperty("com.android.tools.r8.forceIRForCfToCfDesugar") != null;
    public boolean disableMappingToOriginalProgramVerification = false;
    public boolean allowInvalidCfAccessFlags =
        System.getProperty("com.android.tools.r8.allowInvalidCfAccessFlags") != null;
    public boolean verifyInputs = System.getProperty("com.android.tools.r8.verifyInputs") != null;
    // TODO(b/177333791): Set to true
    public boolean checkForNotExpandingMainDexTracingResult = false;
    public Set<String> allowedUnusedDontWarnPatterns = new HashSet<>();
    public boolean enableTestAssertions =
        System.getProperty("com.android.tools.r8.enableTestAssertions") != null;
    public boolean disableMarkingMethodsFinal =
        System.getProperty("com.android.tools.r8.disableMarkingMethodsFinal") != null;
    public boolean disableMarkingClassesFinal =
        System.getProperty("com.android.tools.r8.disableMarkingClassesFinal") != null;
    public boolean disableMinification =
        parseSystemPropertyOrDefault("com.android.tools.r8.disableMinification", false);
    public boolean disableRepackaging =
        parseSystemPropertyOrDefault("com.android.tools.r8.disableRepackaging", false);
    public boolean testEnableTestAssertions = false;
    public boolean keepMetadataInR8IfNotRewritten = true;

    // Flag to pass through the resources in META-INF/services in D8. A data resource consumer
    // still needs to be specified as well. Please consider using enableServiceLoader() on the
    // TestBuilder if possible.
    public boolean enableD8MetaInfServicesPassThrough = false;

    public boolean verifyKeptGraphInfo = false;

    public boolean readInputStackMaps = true;
    public boolean disableStackMapVerification = false;

    public boolean disableShortenLiveRanges = false;

    public boolean emitDebugLocalStartBeforeDefaultEvent = false;

    public boolean disableSyntheticMarkerAttributeWriting = false;

    // Option for testing outlining with interface array arguments, see b/132420510.
    public boolean allowOutlinerInterfaceArrayArguments = false;

    public int limitNumberOfClassesPerDex = -1;

    public MinifierTestingOptions minifier = new MinifierTestingOptions();

    // Testing hooks to trigger effects in various compiler places.
    public Runnable hookInIrConversion = null;

    public static class MinifierTestingOptions {

      public Comparator<DexMethod> interfaceMethodOrdering = null;

      public Comparator<? super DexClassAndMethod> getInterfaceMethodOrderingOrDefault(
          Comparator<DexClassAndMethod> comparator) {
        if (interfaceMethodOrdering != null) {
          return (a, b) -> interfaceMethodOrdering.compare(a.getReference(), b.getReference());
        }
        return comparator;
      }
    }

    public boolean measureProguardIfRuleEvaluations = false;
    public ProguardIfRuleEvaluationData proguardIfRuleEvaluationData =
        new ProguardIfRuleEvaluationData();

    public static class ProguardIfRuleEvaluationData {

      public int numberOfProguardIfRuleClassEvaluations = 0;
      public int numberOfProguardIfRuleMemberEvaluations = 0;
    }

    public Consumer<ProgramMethod> callSiteOptimizationInfoInspector =
        ConsumerUtils.emptyConsumer();

    public Predicate<DexMethod> cfByteCodePassThrough = null;

    public boolean enableExperimentalMapFileVersion = false;

    public boolean alwaysGenerateLambdaFactoryMethods = false;

    public boolean listIterationRewritingRewriteInterfaces =
        "all".equals(System.getProperty("com.android.tools.r8.enableListIterationRewriting"));
    // Used by unit tests.
    public boolean listIterationRewritingRewriteCustomIterators =
        isSystemPropertySet("com.android.tools.r8.enableListIterationRewriting");
    // Testing flag to always generate D8 lambda accessors.
    public boolean forceLambdaAccessorInD8 = false;

    // Allow testing any class file version (typically requires R8 without relocated dependencies
    // and a newer version of ASM on classpath).
    public boolean allowAnyClassFileVersion =
        isSystemPropertySet("com.android.tools.r8.allowAnyClassFileVersion");
    public CfVersion supportedCfVersionForTesting = null;

    public boolean forceIntTypeForClassIdField = false;

    public boolean enableStringConcatFactoryForDex = false;
  }

  public boolean forTesting(Supplier<Boolean> test) {
    return testing.enableTestAssertions ? test.get() : true;
  }

  public MapVersion getMapFileVersion() {
    return testing.enableExperimentalMapFileVersion
        ? MapVersion.MAP_VERSION_EXPERIMENTAL
        : MapVersion.STABLE;
  }

  public boolean isMergedClassInformationSupported() {
    return MergedClassesInformation.isSupported(getMapFileVersion());
  }

  @VisibleForTesting
  public void disableNameReflectionOptimization() {
    // Use this util to disable get*Name() computation if the main intention of tests is checking
    // const-class, e.g., canonicalization, or some test classes' only usages are get*Name().
    enableNameReflectionOptimization = false;
  }

  private boolean hasMinApi(AndroidApiLevel level) {
    return getMinApiLevel().isGreaterThanOrEqualTo(level);
  }

  /**
   * Predicate to guard on the support of a language feature.
   *
   * <p>Note that if not desugaring or compiling to DEX, then the output is a mapping of the input
   * and thus all parts should be representable (assuming the compiler has support for them).
   */
  private boolean hasFeaturePresentFrom(AndroidApiLevel level) {
    if (desugarState.isOn() || isGeneratingDex()) {
      return level != null && hasMinApi(level);
    }
    // If not desugaring and not compiling to DEX, then the API level is effectively ignored and
    // we assume that everything in the input is supported in the output.
    assert minApiLevel.equals(B);
    return true;
  }

  /**
   * Predicate to guard against the possible presence of a VM bug.
   *
   * <p>Note that if the compilation is not desugaring to a min-api or targeting DEX at a min-api,
   * then the bug is assumed to be present as the CF output could be further compiled to any target.
   */
  private boolean canHaveBugPresentUntilExclusive(AndroidApiLevel level) {
    if (desugarState.isOn() || isGeneratingDex()) {
      return level == null || !hasMinApi(level);
    }
    assert minApiLevel.equals(B);
    return true;
  }

  private boolean canHaveBugPresentUntilInclusive(AndroidApiLevel level) {
    if (desugarState.isOn() || isGeneratingDex()) {
      return level == null || !getMinApiLevel().isGreaterThan(level);
    }
    assert minApiLevel.equals(B);
    return true;
  }

  /**
   * Allow access modification of synthetic lambda implementation methods in D8 to avoid generating
   * an excessive amount of accessibility bridges. In R8, the lambda implementation methods are
   * inlined into the synthesized accessibility bridges, thus we don't allow access modification.
   */
  public boolean canAccessModifyLambdaImplementationMethods(AppView<?> appView) {
    return !appView.enableWholeProgramOptimizations();
  }

  /**
   * Dex2Oat issues a warning for abstract methods on non-abstract classes, so we never allow this.
   *
   * <p>Note that having an invoke instruction that targets an abstract method on a non-abstract
   * class will fail with a verification error on Dalvik. Therefore, this must not be more
   * permissive than {@code return minApiLevel >= AndroidApiLevel.L.getLevel()}.
   *
   * <p>See b/132953944.
   */
  @SuppressWarnings("ConstantConditions")
  public boolean canUseAbstractMethodOnNonAbstractClass() {
    boolean result = false;
    assert !(result && canHaveDalvikAbstractMethodOnNonAbstractClassVerificationBug());
    return result;
  }

  public boolean canUseConstClassInstructions(CfVersion cfVersion) {
    assert isGeneratingClassFiles();
    return cfVersion.isGreaterThanOrEqualTo(requiredCfVersionForConstClassInstructions());
  }

  public CfVersion requiredCfVersionForConstClassInstructions() {
    assert isGeneratingClassFiles();
    return CfVersion.V1_5;
  }

  public static AndroidApiLevel invokePolymorphicOnMethodHandleApiLevel() {
    return AndroidApiLevel.O;
  }

  public boolean canUseInvokePolymorphicOnMethodHandle() {
    return hasFeaturePresentFrom(invokePolymorphicOnMethodHandleApiLevel());
  }

  public static AndroidApiLevel invokePolymorphicOnVarHandleApiLevel() {
    return AndroidApiLevel.P;
  }

  public boolean canUseInvokePolymorphicOnVarHandle() {
    return hasFeaturePresentFrom(invokePolymorphicOnMethodHandleApiLevel());
  }

  public static AndroidApiLevel constantMethodHandleApiLevel() {
    return AndroidApiLevel.P;
  }

  public boolean canUseConstantMethodHandle() {
    return hasFeaturePresentFrom(constantMethodHandleApiLevel());
  }

  public static AndroidApiLevel constantMethodTypeApiLevel() {
    return AndroidApiLevel.P;
  }

  public boolean canUseConstantMethodType() {
    return hasFeaturePresentFrom(constantMethodTypeApiLevel());
  }

  public static AndroidApiLevel invokeCustomApiLevel() {
    return AndroidApiLevel.O;
  }

  public boolean canUseInvokeCustom() {
    return hasFeaturePresentFrom(invokeCustomApiLevel());
  }

  public boolean canUseInvokeCustomWithStringConcatFactory(CfVersion cfVersion) {
    return (isGeneratingClassFiles()
            && cfVersion.isGreaterThanOrEqualTo(CfVersion.V9)
            && !isCfDesugaring())
        || (isGeneratingDex() && getTestingOptions().enableStringConcatFactoryForDex);
  }

  public static AndroidApiLevel constantDynamicApiLevel() {
    return null;
  }

  public boolean canUseConstantDynamic() {
    return hasFeaturePresentFrom(constantDynamicApiLevel());
  }

  public static AndroidApiLevel defaultAndStaticInterfaceMethodsApiLevel() {
    return AndroidApiLevel.N;
  }

  public static AndroidApiLevel defaultInterfaceMethodsApiLevel() {
    return defaultAndStaticInterfaceMethodsApiLevel();
  }

  public static AndroidApiLevel staticInterfaceMethodsApiLevel() {
    return defaultAndStaticInterfaceMethodsApiLevel();
  }

  public boolean canUseDefaultAndStaticInterfaceMethods() {
    return hasFeaturePresentFrom(defaultInterfaceMethodsApiLevel());
  }

  public static AndroidApiLevel privateInterfaceMethodsApiLevel() {
    return AndroidApiLevel.N;
  }

  public boolean canUsePrivateInterfaceMethods() {
    return hasFeaturePresentFrom(privateInterfaceMethodsApiLevel());
  }

  // TODO(b/538384517): Remove the testing option and always emit DEX version 035 up to API 30.
  public boolean isDexVersion35UpToApi30Enabled() {
    return testing.enableDexVersion35UpToApi30
        && isGeneratingDex()
        && canUseDefaultAndStaticInterfaceMethods()
        && !canUseNestBasedAccess()
        && getMinApiLevel().isLessThanOrEqualTo(AndroidApiLevel.R);
  }

  public static AndroidApiLevel varHandleApiLevel() {
    return AndroidApiLevel.T;
  }

  public boolean canUseVarHandle() {
    return hasFeaturePresentFrom(varHandleApiLevel());
  }

  public boolean canUseNestBasedAccess() {
    return (hasFeaturePresentFrom(null) || emitNestAnnotationsInDex) && !forceNestDesugaring;
  }

  public boolean canUseSealedClasses() {
    return hasFeaturePresentFrom(AndroidApiLevel.U) || emitPermittedSubclassesAnnotationsInDex;
  }

  public boolean canLeaveStaticInterfaceMethodInvokes() {
    return hasFeaturePresentFrom(AndroidApiLevel.L);
  }

  public boolean canUseTwrCloseResourceMethod() {
    return hasFeaturePresentFrom(AndroidApiLevel.K);
  }

  public boolean canUseSpacesInSimpleName() {
    return itemFactory.getSkipNameValidationForTesting()
        || hasFeaturePresentFrom(AndroidApiLevel.R);
  }

  public boolean enableBackportedMethodRewriting() {
    return desugarState.isOn();
  }

  public boolean enableTryWithResourcesDesugaring() {
    switch (tryWithResourcesDesugaring) {
      case Off:
        return false;
      case Auto:
        return desugarState.isOn() && !canUseTwrCloseResourceMethod();
    }
    throw new Unreachable();
  }

  public boolean canUseDexPc2PcAsDebugInformation() {
    return isGeneratingDex() && lineNumberOptimization.isOn();
  }

  // Debug entries may be dropped only if the source file content allows being omitted from
  // stack traces, or if the VM will report the source file even with a null valued debug info.
  public boolean allowDiscardingResidualDebugInfo() {
    if (isGeneratingDex() && hasMinApi(AndroidApiLevel.CINNAMON_BUN)) {
      return true;
    }
    return sourceFileProvider != null && sourceFileProvider.allowDiscardingSourceFile();
  }

  public boolean allowDiscardingResidualDebugInfo(DexProgramClass clazz) {
    if (isGeneratingDex() && hasMinApi(AndroidApiLevel.CINNAMON_BUN)) {
      return true;
    }
    DexString sourceFile = clazz.getSourceFile();
    return sourceFile == null
        || sourceFile.isIdenticalTo(itemFactory.defaultSourceFileAttribute)
        || sourceFile.isIdenticalTo(itemFactory.pgSourceFileAttribute);
  }

  public boolean allowDiscardingResidualDebugInfo(ProgramMethod method) {
    return allowDiscardingResidualDebugInfo(method.getHolder());
  }

  /**
   * Note that pc-based debug info cannot be discarded purely based on this because of differing
   * behaviour in regards to source files (see {@link #allowDiscardingResidualDebugInfo}).
   */
  public boolean isNativePcDebugInfoSupported() {
    return isGeneratingDex() && hasMinApi(AndroidApiLevel.O);
  }

  public boolean canUseNativeDexPcInsteadOfDebugInfo() {
    return canUseDexPc2PcAsDebugInformation()
        && isNativePcDebugInfoSupported()
        && allowDiscardingResidualDebugInfo();
  }

  public boolean canUseNativeDexPcInsteadOfDebugInfo(ProgramMethod method) {
    return canUseDexPc2PcAsDebugInformation()
        && isNativePcDebugInfoSupported()
        && allowDiscardingResidualDebugInfo(method);
  }

  /**
   * Same as {@link #canUseNativeDexPcInsteadOfDebugInfo()} but it is only about the representation,
   * not rewriting and is assuming a D8 compilation (no sourceFileProvider).
   */
  public boolean canEncodeDexPcNativelyInsteadOfDebugInfo(DexProgramClass clazz) {
    return isNativePcDebugInfoSupported() && allowDiscardingResidualDebugInfo(clazz);
  }

  public boolean shouldMaterializeLineInfoForNativePcEncoding(ProgramMethod method) {
    assert method.getDefinition().getCode().asDexCode() != null;
    assert method.getDefinition().getCode().asDexCode().getDebugInfo() == null;
    return method.getHolder().originatesFromDexResource()
        && canUseNativeDexPcInsteadOfDebugInfo(method);
  }

  public boolean isInterfaceMethodDesugaringEnabled() {
    // This condition is to filter out tests that never set program consumer.
    if (!hasConsumer()) {
      return false;
    }
    return desugarState.isOn()
        && interfaceMethodDesugaring == OffOrAuto.Auto
        && !canUseDefaultAndStaticInterfaceMethods();
  }

  public boolean canHaveMissingImplementsAutoCloseableInterface() {
    return getMinApiLevel().isLessThanOrEqualTo(AndroidApiLevel.V);
  }

  public boolean shouldDesugarAutoCloseable() {
    return desugarState.isOn()
        && getMinApiLevel().isGreaterThanOrEqualTo(AndroidApiLevel.K)
        && canHaveMissingImplementsAutoCloseableInterface();
  }

  public boolean isSwitchRewritingEnabled() {
    return enableSwitchRewriting && !debug;
  }

  public boolean isStringSwitchConversionEnabled() {
    return enableStringSwitchConversion && !debug;
  }

  public boolean canUseMultidex() {
    assert isGeneratingDex();
    return intermediate || hasMinApi(AndroidApiLevel.L);
  }

  public static AndroidApiLevel containerDexApiLevel() {
    return AndroidApiLevel.BAKLAVA;
  }

  public boolean enableContainerDex() {
    assert isGeneratingDex();
    return getTestingOptions().forceDexContainerFormat;
  }

  public boolean enableConstString20() {
    // TODO(b/556098237): This should check hasMinApi(AndroidApiLevel.D) when MAIN is bumped.
    assert AndroidApiLevel.MAIN.getMajor() == 38;
    return enableContainerDex()
        && hasMinApi(AndroidApiLevel.MAIN)
        && getTestingOptions().enableDexConstString20;
  }

  public boolean canUseJavaLangVarHandleStoreStoreFence(DexDefinitionSupplier definitions) {
    if (isGeneratingDex() && hasMinApi(AndroidApiLevel.T)) {
      DexItemFactory factory = definitions.dexItemFactory();
      return definitions.hasDefinitionFor(factory.javaLangInvokeVarHandleMembers.storeStoreFence);
    }
    return false;
  }

  public boolean canUseJavaUtilObjects() {
    return hasFeaturePresentFrom(AndroidApiLevel.K);
  }

  public boolean canUseJavaUtilObjectsIsNull() {
    return hasFeaturePresentFrom(AndroidApiLevel.N);
  }

  public boolean canUseJavaUtilObjectsNonNull() {
    return isGeneratingDex() && hasFeaturePresentFrom(AndroidApiLevel.N);
  }

  public boolean canUseSuppressedExceptions() {
    // TODO(b/214239152): Suppressed exceptions are @hide from at least 4.0.1 / Android I / API 14.
    return hasFeaturePresentFrom(AndroidApiLevel.K);
  }

  public boolean canUseAssertionErrorTwoArgumentConstructor() {
    return hasFeaturePresentFrom(AndroidApiLevel.K);
  }

  public boolean canUseCanonicalizedCodeObjects() {
    return hasFeaturePresentFrom(AndroidApiLevel.S);
  }

  public boolean canAssumeSdkIntFull() {
    // TODO(b/450775431): Support modeling SDK_INT_FULL below BAKLAVA via delayed backporting.
    return isGeneratingDex()
        && hasMinApi(AndroidApiLevel.BAKLAVA)
        && getMinApiLevel().isLessThanOrEqualTo(AndroidApiLevel.LATEST);
  }

  public void forEachSynthesizedMinApiField(ObjIntConsumer<DexField> consumer) {
    if (!isGeneratingDex()) {
      return;
    }
    AndroidApiLevel minApi = getMinApiLevel();
    consumer.accept(dexItemFactory().androidOsBuildVersionMembers.SDK_INT, minApi.getMajor());
    if (canAssumeSdkIntFull()) {
      consumer.accept(
          dexItemFactory().androidOsBuildVersionMembers.SDK_INT_FULL,
          AndroidSdkIntFullEncoding.encode(minApi));
    }
  }

  public CfVersion classFileVersionAfterDesugaring(CfVersion version) {
    assert isGeneratingClassFiles();
    if (!isDesugaring()) {
      return version;
    }
    CfVersion maxVersionAfterDesugar =
        canUseDefaultAndStaticInterfaceMethods() ? CfVersion.V1_8 : CfVersion.V1_7;
    return Ordered.min(maxVersionAfterDesugar, version);
  }

  // The Apache Harmony-based AssertionError constructor which takes an Object on API 15 and older
  // calls the Error supertype constructor with null as the exception cause. This prevents
  // subsequent calls to initCause() because its implementation checks that cause==this before
  // allowing a cause to be set.
  //
  // https://android.googlesource.com/platform/libcore/+/refs/heads/ics-mr1/luni/src/main/java/java/lang/AssertionError.java#56
  public boolean canInitCauseAfterAssertionErrorObjectConstructor() {
    return hasFeaturePresentFrom(AndroidApiLevel.J);
  }

  // Art had a bug (b/68761724) for Android N and O in the arm32 interpreter
  // where an aget-wide instruction using the same register for the array
  // and the first register of the result could lead to the wrong exception
  // being thrown on out of bounds.
  public boolean canUseSameArrayAndResultRegisterInArrayGetWide() {
    return hasFeaturePresentFrom(AndroidApiLevel.P);
  }

  // Some Lollipop versions of Art found in the wild perform invalid bounds
  // check elimination. There is a fast path of loops and a slow path.
  // The bailout to the slow path is performed too early and therefore
  // the array-index variable might not be defined in the slow path code leading
  // to use of undefined registers as indices into arrays. The result
  // is ArrayIndexOutOfBounds exceptions.
  //
  // In an attempt to help these Art VMs, all single-width constants are initialized and not moved.
  //
  // There is no guarantee that this works, but it does make the problem
  // disappear on the one known instance of this problem.
  //
  // See b/69364976 and b/77996377.
  public boolean canHaveBoundsCheckEliminationBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.M);
  }

  // MediaTek JIT compilers for KitKat phones did not implement the not
  // instruction as it was not generated by DX. Therefore, apps containing
  // not instructions would crash if the code was JIT compiled. Therefore,
  // we can only use not instructions if we are targeting Art-based
  // phones.
  public boolean canUseNotInstruction() {
    return hasFeaturePresentFrom(AndroidApiLevel.L);
  }

  // Art before M has a verifier bug where the type of the contents of the receiver register is
  // assumed to not change. If the receiver register is reused for something else the verifier
  // will fail and the code will not run.
  public boolean canHaveThisTypeVerifierBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.M);
  }

  // Art crashes if we do dead reference elimination of the receiver in release mode and Art
  // is asked for the |this| object over a JDWP connection at a point where the receiver
  // register has been clobbered.
  //
  // See b/116683601 and b/116837585.
  public boolean canHaveThisJitCodeDebuggingBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.Q) && debug;
  }

  // The dalvik jit had a bug where the long operations add, sub, or, xor and and would write
  // the first part of the result long before reading the second part of the input longs.
  //
  // The same issue was seen on an Android 23 device running x86.
  public boolean canHaveOverlappingLongRegisterBug() {
    return canHaveBugPresentUntilInclusive(AndroidApiLevel.M);
  }

  // Some dalvik versions found in the wild perform invalid JIT compilation of cmp-long
  // instructions where the result register overlaps with the input registers.
  // See b/74084493.
  //
  // The same dalvik versions also have a bug where the JIT compilation of code such as:
  //
  // void method(long l) {
  //  if (l < 0) throw new RuntimeException("less than");
  //  if (l == 0) throw new RuntimeException("equal");
  // }
  //
  // Will enter the case for l==0 even when l is non-zero. The code generated for this is of
  // the form:
  //
  // 0:   0x00: ConstWide16         v0, 0x0000000000000000 (0)
  // 1:   0x02: CmpLong             v2, v4, v0
  // 2:   0x04: IfLtz               v2, 0x0c (+8)
  // 3:   0x06: IfNez               v2, 0x0a (+4)
  //
  // However, the jit apparently clobbers the input register in the IfLtz instruction. Therefore,
  // for dalvik VMs we have to instead generate the following code:
  //
  // 0:   0x00: ConstWide16         v0, 0x0000000000000000 (0)
  // 1:   0x02: CmpLong             v2, v4, v0
  // 2:   0x04: IfLtz               v2, 0x0e (+10)
  // 3:   0x06: CmpLong             v2, v4, v0
  // 4:   0x08: IfNez               v2, 0x0c (+4)
  //
  // See b/75408029.
  public boolean canHaveCmpLongBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.L);
  }

  // Some Lollipop VMs crash if there is a const instruction between a cmp and an if instruction.
  //
  // Crashing code:
  //
  //    :goto_0
  //    cmpg-float v0, p0, p0
  //    const/4 v1, 0
  //    if-gez v0, :cond_0
  //    add-float/2addr p0, v1
  //    goto :goto_0
  //    :cond_0
  //    return p0
  //
  // Working code:
  //    :goto_0
  //    const/4 v1, 0
  //    cmpg-float v0, p0, p0
  //    if-gez v0, :cond_0
  //    add-float/2addr p0, v1
  //    goto :goto_0
  //    :cond_0
  //    return p0
  //
  // See b/115552239.
  public boolean canHaveCmpIfFloatBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.M);
  }

  // Some Lollipop VMs incorrectly optimize code with mul2addr instructions. In particular,
  // the following hash code method produces wrong results after optimizations:
  //
  //    0:   0x00: IgetObject          v0, v3, Field java.lang.Class MultiClassKey.first
  //    1:   0x02: InvokeVirtual       { v0 } Ljava/lang/Object;->hashCode()I
  //    2:   0x05: MoveResult          v0
  //    3:   0x06: Const16             v1, 0x001f (31)
  //    4:   0x08: MulInt2Addr         v1, v0
  //    5:   0x09: IgetObject          v2, v3, Field java.lang.Class MultiClassKey.second
  //    6:   0x0b: InvokeVirtual       { v2 } Ljava/lang/Object;->hashCode()I
  //    7:   0x0e: MoveResult          v2
  //    8:   0x0f: AddInt2Addr         v1, v2
  //    9:   0x10: Return              v1
  //
  // It seems that the issue is the MulInt2Addr instructions. Avoiding that, the VM computes
  // hash codes correctly also after optimizations.
  //
  // This issue has only been observed on a Verizon Ellipsis 8 tablet. See b/76115465.
  public boolean canHaveMul2AddrBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.M);
  }

  // Some Marshmallow VMs create an incorrect doubly-linked list of instructions. When the VM
  // attempts to create a fixup for a Cortex 53 long add/sub issue, it may diverge due to the cyclic
  // list.
  //
  // See b/77842465.
  public boolean canHaveDex2OatLinkedListBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.N);
  }

  // dex2oat on Marshmallow VMs does aggressive inlining which can eat up all the memory on
  // devices for self-recursive methods.
  //
  // See b/111960171
  public boolean canHaveDex2OatInliningIssue() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.N);
  }

  // Some Android 7.0 and 7.1 devices have a bug in the dex optimizer (dex2oat) that causes a
  // crash if the number of type-ids exceeds 32768.
  //
  // See b/542922150.
  public boolean canHaveTypeIdOver32KIssue() {
    return canHaveBugPresentUntilInclusive(AndroidApiLevel.N_MR1);
  }

  // Some Android 15 devices have a bug in ART pattern substitution for small constructors where
  // field index 65535 (0xffff) is treated as a sentinel terminator, causing field assignments to
  // be omitted.
  //
  // See b/548528931.
  public boolean canHaveFieldId65535Issue() {
    return canHaveBugPresentUntilInclusive(AndroidApiLevel.V);
  }

  // Art 7.0.0 and later Art JIT may perform an invalid optimization if a string new-instance does
  // not flow directly to the init call.
  //
  // See b/78493232 and b/80118070.
  public boolean canHaveArtStringNewInitBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.Q);
  }

  // Dalvik tracing JIT may perform invalid optimizations when int/float values are converted to
  // double and used in arithmetic operations.
  //
  // See b/77496850.
  public boolean canHaveNumberConversionRegisterAllocationBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.L);
  }

  // Some Lollipop mediatek VMs have a peculiar bug where the inliner crashes if there is a
  // simple constructor that just forwards its arguments to the super constructor. Strangely,
  // this happens only for specific signatures: so far the only reproduction we have is for
  // a constructor accepting two doubles and one object.
  //
  // To workaround this we insert a materializing const instruction before the super init
  // call. Having a temporary register seems to disable the buggy optimizations.
  //
  // See b/68378480.
  public boolean canHaveForwardingInitInliningBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.M);
  }

  // Some Lollipop x86_64 VMs have a bug causing a segfault if an exception handler directly targets
  // a conditional-loop header. This cannot happen for debug builds as the existence of a
  // move-exception instruction will ensure a non-direct target.
  //
  // To workaround this in release builds, we insert a materializing nop instruction in the
  // exception handler forcing it not directly target any loop header.
  //
  // See b/111337896.
  public boolean canHaveExceptionTargetingLoopHeaderBug() {
    assert isGeneratingDex();
    return !debug && canHaveBugPresentUntilExclusive(AndroidApiLevel.M);
  }

  // The Dalvik tracing JIT can trace past the end of the instruction stream and end up
  // parsing non-code bytes as code (typically leading to a crash). See b/117907456.
  //
  // In order to workaround this we insert a goto past the throw, and another goto after the throw
  // jumping back to the throw.

  // We used to insert a empty loop at the end, however, mediatek has an optimizer
  // on lollipop devices that cannot deal with an unreachable infinite loop, so we
  // couldn't do that. See b/119895393.
  // We also could not insert any dead code (e.g. a return) because that would make mediatek
  // dominator calculations on 7.0.0 crash. See b/128926846.
  public boolean canHaveTracingPastInstructionsStreamBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.L);
  }

  // The art verifier incorrectly propagates type information for the following pattern:
  //
  //  move vA, vB
  //  instance-of vB, vA, Type
  //  if-eqz/nez vB
  //
  // In that case it will assume that vB has object type after the if. Therefore, if the
  // result of the instance-of operation is reused in a boolean context the verifier will
  // fail with a type conflict.
  //
  // In order to make sure that cannot happen, we insert a nop between the move and
  // the instance-of instruction so that this pattern in the art verifier does not
  // match.
  //
  //  move vA, vB
  //  nop
  //  instance-of vB, vA, Type
  //  if-eqz/nez vB
  //
  // This happens rarely, but it can happen in debug mode where the move
  // put a value into a new register which has associated locals information.
  //
  // Fixed in Android Q, see b/120985556.
  public boolean canHaveArtInstanceOfVerifierBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.Q);
  }

  // The art verifier incorrectly propagates type information for instance-of instructions that
  // always evaluate to false (b/288273207, b/335663487, b/572278427).
  //
  // Type t = new Type()
  // Object o = t
  // if (o instanceof UnrelatedToType) {
  //   t.f <- VerifyError: Cannot read field f from object of type UnrelatedToType.
  // }
  //
  // This can happen with D8, but is most likely to hit in R8 after inlining.
  //
  // Not known when/if Art will fix this.
  public boolean canHaveArtFalsyInstanceOfVerifierBug() {
    return true;
  }

  // Some Art Lollipop version do not deal correctly with long-to-int conversions.
  //
  // In particular, the following code performs an out of bounds array access when the
  // long loaded from the long array is very large (has non-zero values in the upper 32 bits).
  //
  //   aget-wide v9, v3, v1
  //   long-to-int v9, v9
  //   aget-wide v10, v3, v9
  //
  // The issue seems to be that the higher bits of the 64-bit register holding the long
  // are not cleared and the integer is therefore a 64-bit integer that is not truncated
  // to 32 bits.
  //
  // As a workaround, we do not allow long-to-int to have the same source and target register
  // for min-apis where lollipop devices could be targeted.
  //
  // See b/80262475.
  public boolean canHaveLongToIntBug() {
    // We have only seen this happening on Lollipop arm64 backends. We have tested on
    // Marshmallow and Nougat arm64 devices and they do not have the bug.
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.M);
  }

  // The Art VM for Android N through P has a bug in the JIT that means that if the same
  // exception block with a move-exception instruction is targeted with more than one type
  // of exception the JIT will incorrectly assume that the exception object has one of these
  // types and will optimize based on that one type instead of taking all the types into account.
  //
  // In order to workaround that, we always generate distinct move-exception instructions for
  // distinct dex types.
  //
  // See b/120164595.
  public boolean canHaveExceptionTypeBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.Q);
  }

  // Art 4.0.4 fails with a verification error when a null-literal is being passed directly to an
  // aget instruction. We therefore need to be careful when performing trivial check-cast
  // elimination of check-cast instructions where the value being cast is the constant null.
  // See b/123269162.
  public boolean canHaveArtCheckCastVerifierBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.J);
  }

  // The verifier will merge A[] and B[] to Object[], even when both A and B implement an interface
  // I, i.e., the join should have been I[]. This can lead to verification errors when the value is
  // used as an I[].
  //
  // See b/69826014.
  public boolean canHaveIncorrectJoinForArrayOfInterfacesBug() {
    return true;
  }

  // Art 7 and up to 15 can fail access check for array clone calls from within interface methods.
  // See b/342802978.
  public boolean canHaveArtArrayCloneFromInterfaceMethodBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.BAKLAVA);
  }

  // The dalvik verifier will crash the program if there is a try catch block with an exception
  // type that does not exist.
  // We don't do anything special about this, except that we don't inline methods that have a
  // catch handler with the ReflectiveOperationException type, i.e., if the program did not crash
  // in the non R8 case it should not in the R8 case.
  // Currently we handle only the ReflectiveOperationException, but there could be other exceptions.
  // We do this for all pre art version, in case we add more Exception types later on. The
  // problem is there for all dalvik vms, but the exception was added in api level 19
  // so we don't see it there.
  //
  // See b/131349148
  public boolean canHaveDalvikCatchHandlerVerificationBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.L);
  }

  // Having an invoke instruction that targets an abstract method on a non-abstract class will fail
  // with a verification error.
  //
  // See b/132953944.
  public boolean canHaveDalvikAbstractMethodOnNonAbstractClassVerificationBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.L);
  }

  // On dalvik we see issues when using an int value in places where a boolean, byte, char, or short
  // is expected.
  //
  // For example, if we inline the following method into the call site:
  //   public int value;
  //   public boolean getValue() {
  //     return value;
  //   }
  //
  // See also b/134304597 and b/124152497.
  public boolean canHaveDalvikIntUsedAsNonIntPrimitiveTypeBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.L);
  }

  // The standard library prior to API 19 did not contain a ZipFile that implemented Closable.
  //
  // See b/177532008.
  public boolean canHaveZipFileWithMissingCloseableBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.K);
  }

  // Some versions of Dalvik had a bug where a switch with a MAX_INT key would still go to
  // the default case when switching on the value MAX_INT.
  //
  // See b/177790310.
  public boolean canHaveSwitchMaxIntBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.K);
  }

  // On Dalvik the methods Integer.parseInt and Long.parseLong does not support strings with a '+'
  // prefix
  //
  // See b/182137865.
  public boolean canParseNumbersWithPlusPrefix() {
    return hasFeaturePresentFrom(AndroidApiLevel.L);
  }

  // Lollipop and Marshmallow devices do not correctly handle invoke-super when the static holder
  // is higher up in the hierarchy than the method that the invoke-super should resolve to.
  //
  // See b/215573892.
  public boolean canHaveSuperInvokeBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.N);
  }

  // Android 5.0 does not correctly handle invoke-super instructions that resolve to an abstract
  // method.
  //
  // See b/213581039.
  public boolean canHaveSuperInvokeToAbstractMethodBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.L_MR1);
  }

  // Dalvik does not support invoke-super instructions that target interfaces.
  public boolean canHaveSuperInvokeToInterfaceMethodBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.L);
  }

  // Some Dalvik and Art MVs does not support interface invokes to Object
  // members not explicitly defined on the symbolic reference of the
  // interface invoke. In these cases rewrite to a virtual invoke with
  // the symbolic reference java.lang.Object.
  //
  // The support was added in Android O, however at least for j.l.CharSequence.equals the handling
  // in Art was incorrect (b/231450655). Further down the line b/271408544 indicate that it is not
  // until Android S that this is working.
  //
  // javac started generating code like this with the fix for JDK-8272564, which will be part of
  // JDK 18.
  //
  // See b/218298666.
  //
  // Art also had a bug in Android T, where this could lead to undefined behaviour (interpreter
  // only).
  //
  // See b/326661821 (details in b/326661821#comment33).
  public boolean canHaveInvokeInterfaceToObjectMethodBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.U);
  }

  // Until we fully drop support for API levels < 16, we have to emit an empty annotation set to
  // work around a DALVIK bug. See b/36951668.
  public boolean canHaveDalvikEmptyAnnotationSetBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.J_MR1);
  }

  public boolean canHaveNonReboundConstructorInvoke() {
    // TODO(b/324527514): Supported on API level L and higher, but we currently do not allow
    //  non-rebound constructors since we need to account for non-rebound method references when
    //  looking for fresh constructor signatures.
    return false;
  }

  // b/238399429 Some art 6 vms have issues with multiple monitors in the same method
  // Don't inline code with monitors into methods that already have monitors.
  public boolean canHaveIssueWithInlinedMonitors() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.N);
  }

  // b/272725341. ART 11 and 12 re-introduced hard verification errors when unable to compute
  // subtype relationship when no other verification issues exists in code.
  // Moreover, seemingly when combined with monitors, ART 6 up to ART 12 (exclusive) may
  // additionally fail verification, incorrectly reporting "monitor-exit on non-object (Conflict)"
  // on valid code.
  public boolean canHaveVerifyErrorForUnknownUnusedReturnValue() {
    return isGeneratingDex() && canHaveBugPresentUntilExclusive(AndroidApiLevel.T);
  }

  public boolean canInitNewInstanceUsingSuperclassConstructor() {
    return isGeneratingDex() && minApiLevel.isGreaterThanOrEqualTo(AndroidApiLevel.L);
  }

  // b/302826300 Dalvik can vms gives hard verification errors when we rebind program types to
  // library types that are superclasses of unavailable classes on the specific api level.
  // Instead, we should always rebind to just the first library class.
  public boolean canHaveDalvikVerifyErrorOnVirtualInvokeWithMissingClasses() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.L);
  }

  // b/502885276 Some functions with references to sun.misc.Unsafe crash ART when inlined,
  // it is unclear whether it is strictly related to Unsafe or if it is a coincidence.
  public boolean canHaveBugWithInlinedMethodsContainingUnsafe() {
    return isGeneratingDex() && minApiLevel.isLessThanOrEqualTo(AndroidApiLevel.L_MR1);
  }

  // Prior to Android 7.0 (API 24), ART's DexFile::DecodeDebugInfo0 used a single pass to decode
  // both local variable and position information. It iterated over `parameters_size` entries in
  // the debug_info_item alongside a DexFileParameterIterator for the method prototype, and aborted
  // before decoding line numbers if the parameter iterator still had remaining parameters
  // (`if (it.HasNext()) return;`). Therefore, emitting `parameters_size = 0` in shared PC-based
  // debug info items causes methods with one or more parameters to lose line number information in
  // stack traces on Android 5 and 6 (API 21-23). In Android 7.0 (API 24), position decoding was
  // split into DexFile::DecodeDebugPositionInfo, which skips `parameters_size` ULEB128 values
  // without checking the method prototype.
  public boolean canHaveDebugInfoParameterIteratorBug() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.N);
  }

  // Prior to Android 9 (API 28), the dexlayout process in dex2oat expanded debug info tables
  // without consideration for sharing. When many methods share a single large PC-based debug info
  // item, this causes an explosion in memory usage and compilation time during dex2oat
  // speed-profile compilation.
  //
  // See b/231903117.
  public boolean canHaveSharedDebugInfoExplosion() {
    return canHaveBugPresentUntilExclusive(AndroidApiLevel.P);
  }
}
