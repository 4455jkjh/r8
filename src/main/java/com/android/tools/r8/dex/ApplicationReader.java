// Copyright (c) 2016, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.dex;

import static com.android.tools.r8.graph.ClassKind.CLASSPATH;
import static com.android.tools.r8.graph.ClassKind.LIBRARY;
import static com.android.tools.r8.graph.ClassKind.PROGRAM;
import static com.android.tools.r8.utils.ExceptionUtils.unwrapExecutionException;

import com.android.tools.r8.ClassFileResourceProvider;
import com.android.tools.r8.Diagnostic;
import com.android.tools.r8.ProgramResource;
import com.android.tools.r8.ProgramResourceProvider;
import com.android.tools.r8.R8Command.EnsureNonDexProgramResourceProvider;
import com.android.tools.r8.ResourceException;
import com.android.tools.r8.StringResource;
import com.android.tools.r8.dump.DumpOptions;
import com.android.tools.r8.errors.CompilationError;
import com.android.tools.r8.errors.UnsupportedMainDexListUsageDiagnostic;
import com.android.tools.r8.graph.ApplicationReaderMap;
import com.android.tools.r8.graph.ClassKind;
import com.android.tools.r8.graph.DexAnnotation;
import com.android.tools.r8.graph.DexApplication;
import com.android.tools.r8.graph.DexApplicationReadFlags;
import com.android.tools.r8.graph.DexClass;
import com.android.tools.r8.graph.DexClasspathClass;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.graph.DexLibraryClass;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.DirectMappedDexApplication;
import com.android.tools.r8.graph.JarApplicationReader;
import com.android.tools.r8.graph.JarClassFileReader;
import com.android.tools.r8.graph.LazyLoadedDexApplication;
import com.android.tools.r8.graph.LazyLoadedDexApplication.AllClasses;
import com.android.tools.r8.keepanno.ast.KeepDeclaration;
import com.android.tools.r8.naming.ClassNameMapper;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.shaking.MainDexInfo;
import com.android.tools.r8.threading.SynchronizedTaskCollection;
import com.android.tools.r8.threading.TaskCollection;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.AndroidApp;
import com.android.tools.r8.utils.ClassProvider;
import com.android.tools.r8.utils.ClasspathClassCollection;
import com.android.tools.r8.utils.DescriptorUtils;
import com.android.tools.r8.utils.DexVersion;
import com.android.tools.r8.utils.DumpInputFlags;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.InternalProgramClassProvider;
import com.android.tools.r8.utils.LibraryClassCollection;
import com.android.tools.r8.utils.MainDexListParser;
import com.android.tools.r8.utils.ProgramClassCollection;
import com.android.tools.r8.utils.ProgramResourceProviderUtils;
import com.android.tools.r8.utils.StringDiagnostic;
import com.android.tools.r8.utils.internal.ListUtils;
import com.android.tools.r8.utils.timing.Timing;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public class ApplicationReader {

  private final InternalOptions options;
  private final DexItemFactory factory;
  private final Timing timing;
  private final AndroidApp inputApp;

  private DexApplicationReadFlags flags;

  public interface ProgramClassConflictResolver {
    DexProgramClass resolveClassConflict(DexProgramClass a, DexProgramClass b);
  }

  public ApplicationReader(AndroidApp inputApp, InternalOptions options, Timing timing) {
    this.options = options;
    factory = options.itemFactory;
    this.timing = timing;
    this.inputApp = inputApp;
  }

  public LazyLoadedDexApplication read() throws IOException {
    return read((StringResource) null);
  }

  public LazyLoadedDexApplication read(StringResource proguardMap) throws IOException {
    ExecutorService executor = options.getThreadingModule().createSingleThreadedExecutorService();
    try {
      return read(proguardMap, executor);
    } finally {
      executor.shutdown();
    }
  }

  public final LazyLoadedDexApplication read(ExecutorService executorService) throws IOException {
    return read(inputApp.getProguardMapInputData(), executorService);
  }

  public final LazyLoadedDexApplication readWithoutDumping(ExecutorService executorService)
      throws IOException {
    return read(inputApp.getProguardMapInputData(), executorService, DumpInputFlags.noDump());
  }

  public final LazyLoadedDexApplication read(
      StringResource proguardMap, ExecutorService executorService) throws IOException {
    return read(proguardMap, executorService, options.getDumpInputFlags());
  }

  public final LazyLoadedDexApplication read(
      StringResource proguardMap, ExecutorService executorService, DumpInputFlags dumpInputFlags)
      throws IOException {
    assert verifyMainDexOptionsCompatible(inputApp, options);
    dumpApplication(dumpInputFlags);

    if (options.testing.verifyInputs) {
      inputApp.validateInputs();
    }

    timing.begin("DexApplication.read");
    LazyLoadedDexApplication.Builder builder = DexApplication.builder(options);
    SynchronizedTaskCollection<?> tasks = createReaderTaskCollection(executorService);
    try {
      // Still preload some of the classes, primarily for two reasons:
      // (a) class lazy loading is not supported for DEX files
      //     now and current implementation of parallel DEX file
      //     loading will be lost with on-demand class loading.
      // (b) some of the class file resources don't provide information
      //     about class descriptor.
      // TODO: try and preload less classes.
      readProguardMap(proguardMap, builder, tasks);
      ClassReader classReader = new ClassReader(tasks, executorService);
      classReader.readAndAwait(() -> classReader.initializeLazyClassCollection(builder));
      flags = classReader.getDexApplicationReadFlags();
      return builder
          .addDataResourceProviders(inputApp.getProgramResourceProviders())
          .addProgramClasses(classReader.programClasses)
          .setFlags(flags)
          .setKeepDeclarations(classReader.getKeepDeclarations())
          .build(timing);
    } catch (ExecutionException e) {
      throw unwrapExecutionException(e);
    } catch (ResourceException e) {
      throw options.reporter.fatalError(new StringDiagnostic(e.getMessage(), e.getOrigin()));
    } finally {
      timing.end();
    }
  }

  @Deprecated
  public DirectMappedDexApplication readDirectSingleThreaded() throws IOException {
    ExecutorService executor = options.getThreadingModule().createSingleThreadedExecutorService();
    try {
      return readDirect(executor);
    } finally {
      executor.shutdown();
    }
  }

  public DirectMappedDexApplication readDirect(ExecutorService executorService) throws IOException {
    assert verifyMainDexOptionsCompatible(inputApp, options);
    dumpApplication(options.getDumpInputFlags());

    if (options.testing.verifyInputs) {
      inputApp.validateInputs();
    }

    timing.begin("DexApplication.readDirect");
    DirectMappedDexApplication.Builder builder = DirectMappedDexApplication.directBuilder(options);
    SynchronizedTaskCollection<?> tasks = createReaderTaskCollection(executorService);
    try {
      readProguardMap(inputApp.getProguardMapInputData(), builder, tasks);
      ClassReader classReader = new ClassReader(tasks, executorService);
      AllClasses.Builder allClassesBuilder = AllClasses.builder();
      classReader.readAndAwait(
          () -> {
            classReader.acceptClasspathAndLibraryClassCollections(
                allClassesBuilder::setClasspathClasses, allClassesBuilder::setLibraryClasses);
            allClassesBuilder.forceLoadNonProgramClassCollections(options, tasks, timing);
          });
      allClassesBuilder.setProgramClasses(
          ProgramClassCollection.resolveConflicts(classReader.programClasses, options));
      AllClasses allClasses = allClassesBuilder.build(options, timing);
      flags = classReader.getDexApplicationReadFlags();
      return builder
          .addDataResourceProviders(inputApp.getProgramResourceProviders())
          .addProgramClasses(allClasses.getProgramClasses())
          .replaceClasspathClasses(allClasses.getClasspathClasses())
          .replaceLibraryClasses(allClasses.getLibraryClasses())
          .setFlags(flags)
          .setKeepDeclarations(classReader.getKeepDeclarations())
          .build(timing);
    } catch (ExecutionException e) {
      throw unwrapExecutionException(e);
    } catch (ResourceException e) {
      throw options.reporter.fatalError(new StringDiagnostic(e.getMessage(), e.getOrigin()));
    } finally {
      timing.end();
    }
  }

  private SynchronizedTaskCollection<?> createReaderTaskCollection(
      ExecutorService executorService) {
    // Commit all statically known types before starting to read (e.g., java.lang.Object).
    factory.commitPendingItems();
    return new SynchronizedTaskCollection<>(options, executorService);
  }

  private static String getProcessProviderTimingTitle(ProgramResourceProvider provider) {
    return "Process " + EnsureNonDexProgramResourceProvider.unwrap(provider).getClass().getName();
  }

  public final void dump(DumpInputFlags dumpInputFlags) {
    assert verifyMainDexOptionsCompatible(inputApp, options);
    dumpApplication(dumpInputFlags);
  }

  private void dumpApplication(DumpInputFlags dumpInputFlags) {
    DumpOptions dumpOptions = options.dumpOptions;
    if (dumpOptions == null
        || options.partialSubCompilationConfiguration != null
        || !dumpInputFlags.shouldDump(dumpOptions)) {
      return;
    }
    Path dumpOutput = dumpInputFlags.getDumpPath();
    timing.begin("ApplicationReader.dump");
    inputApp.dump(dumpOutput, dumpOptions, options);
    timing.end();
    Diagnostic message = new StringDiagnostic("Dumped compilation inputs to: " + dumpOutput);
    if (dumpInputFlags.shouldFailCompilation()) {
      throw options.reporter.fatalError(message);
    } else if (dumpInputFlags.shouldLogDumpInfoMessage()) {
      options.reporter.info(message);
    }
  }

  public MainDexInfo readMainDexClasses(DexApplication app) {
    return readMainDexClasses(app, flags.hasReadProgramClassFromCf());
  }

  public MainDexInfo readMainDexClassesForR8(DexApplication app) {
    // Officially R8 only support reading CF program inputs, thus we always generate a deprecated
    // diagnostic if main-dex list is used.
    return readMainDexClasses(app, true);
  }

  private MainDexInfo readMainDexClasses(DexApplication app, boolean emitDeprecatedDiagnostics) {
    MainDexInfo.Builder builder = MainDexInfo.none().builder();
    if (inputApp.hasMainDexList()) {
      for (StringResource resource : inputApp.getMainDexListResources()) {
        if (emitDeprecatedDiagnostics) {
          options.reporter.error(new UnsupportedMainDexListUsageDiagnostic(resource.getOrigin()));
        }
        addToMainDexClasses(app, builder, MainDexListParser.parseList(resource, factory));
      }
      if (!inputApp.getMainDexClasses().isEmpty()) {
        if (emitDeprecatedDiagnostics) {
          options.reporter.error(new UnsupportedMainDexListUsageDiagnostic(Origin.unknown()));
        }
        addToMainDexClasses(
            app,
            builder,
            inputApp.getMainDexClasses().stream()
                .map(clazz -> factory.createType(DescriptorUtils.javaTypeToDescriptor(clazz)))
                .collect(Collectors.toList()));
      }
    }
    return builder.buildList();
  }

  private void addToMainDexClasses(
      DexApplication app, MainDexInfo.Builder builder, Iterable<DexType> types) {
    for (DexType type : types) {
      DexProgramClass clazz = app.programDefinitionFor(type);
      if (clazz != null) {
        builder.addList(clazz);
      } else if (!options.ignoreMainDexMissingClasses) {
        options.reporter.warning(
            new StringDiagnostic(
                "Application does not contain `"
                    + type.toSourceString()
                    + "` as referenced in main-dex-list."));
      }
    }
  }

  private static boolean verifyMainDexOptionsCompatible(
      AndroidApp inputApp, InternalOptions options) {
    if (!options.isGeneratingDex()) {
      return true;
    }
    // Native multidex is supported from L, but the compiler supports compiling to L/21 using
    // legacy multidex as there are some devices that have issues with it still.
    AndroidApiLevel nativeMultiDex = AndroidApiLevel.L_MR1;
    if (options.getMinApiLevel().isLessThan(nativeMultiDex)) {
      return true;
    }
    assert options.mainDexKeepRules.isEmpty();
    assert options.mainDexListConsumer == null;
    assert !inputApp.hasMainDexList();
    return true;
  }

  @SuppressWarnings("ReferenceEquality")
  private AndroidApiLevel validateOrComputeMinApiLevel(
      AndroidApiLevel computedMinApiLevel, DexReader dexReader) {
    DexVersion version = dexReader.getDexVersion();
    if (options.getMinApiLevel() == AndroidApiLevel.getDefault()) {
      computedMinApiLevel = computedMinApiLevel.max(AndroidApiLevel.getMinAndroidApiLevel(version));
    } else if (!version.matchesApiLevel(options.getMinApiLevel())) {
      throwIncompatibleDexVersionAndMinApi(version);
    }
    return computedMinApiLevel;
  }

  private void throwIncompatibleDexVersionAndMinApi(DexVersion version) {
    throw new CompilationError(
        "Dex file with version '"
            + version.getIntValue()
            + "' cannot be used with min sdk level '"
            + options.getMinApiLevel().getName()
            + "'.");
  }

  private void readProguardMap(
      StringResource map, DexApplication.Builder<?, ?> builder, TaskCollection<?> tasks)
      throws ExecutionException {
    // Read the Proguard mapping file in parallel with DexCode and DexProgramClass items.
    if (map == null) {
      return;
    }
    tasks.submit(
        () -> {
          try {
            ClassNameMapper.mapperFromStringResource(
                map,
                options.reporter,
                options.mappingComposeOptions().allowEmptyMappedRanges,
                options.testing.enableExperimentalMapFileVersion,
                true,
                tasks,
                builder::setProguardMap);
          } catch (IOException | ResourceException e) {
            throw new CompilationError("Failure to read proguard map file", e, map.getOrigin());
          }
        });
  }

  private static final class ParsedDexInput {
    final DexReader dexReader;
    // A single parser, or one parser per section of a V41 container DEX.
    final List<DexParser<DexProgramClass>> parsers;

    ParsedDexInput(DexReader dexReader, List<DexParser<DexProgramClass>> parsers) {
      this.dexReader = dexReader;
      this.parsers = parsers;
    }
  }

  private static final class ProviderReadResult {
    final List<ProgramResource> dexResources = new ArrayList<>();
    boolean hasReadProgramResourceFromCf;
    boolean isLegacyProvider;
    Exception failure;

    void rethrowFailure() throws ResourceException {
      if (failure instanceof ResourceException) {
        throw (ResourceException) failure;
      }
      if (failure != null) {
        throw (RuntimeException) failure;
      }
    }
  }

  private final class ClassReader {
    private final SynchronizedTaskCollection<?> tasks;
    private final ExecutorService executorService;

    // We use concurrent queues to collect classes since the classes can be collected concurrently.
    private final Queue<DexProgramClass> programClasses = new ConcurrentLinkedQueue<>();
    // Jar application reader to share across all class readers.
    private final DexApplicationReadFlags.Builder readFlagsBuilder =
        DexApplicationReadFlags.builder();
    private final JarApplicationReader application =
        new JarApplicationReader(options, readFlagsBuilder);

    // Flag of which input resource types have flown into the program classes.
    // Note that this is just at the level of the resources having been given.
    // It is possible to have, e.g., an empty dex file, so no classes, but this will still be true
    // as there was a dex resource.
    private boolean hasReadProgramResourceFromCf = false;
    private boolean hasReadProgramResourceFromDex = false;
    // Written by the calling or provider-reader threads on failure and read when queuing or running
    // CF parse tasks so remaining CF work is skipped while draining.
    private volatile boolean aborted;

    ClassReader(SynchronizedTaskCollection<?> tasks, ExecutorService executorService) {
      this.tasks = tasks;
      this.executorService = executorService;
    }

    // Runs the read and awaits all reader tasks. On failure, signals queued CF parse tasks to exit
    // early and drains all background tasks so no work outlives the failed read.
    void readAndAwait(Runnable prepare) throws IOException, ResourceException, ExecutionException {
      try {
        prepare.run();
        readSources();
        timing.time("Await read", () -> tasks.await());
        // Commit all references corresponding to program definitions.
        factory.commitPendingItems();
      } catch (Throwable t) {
        aborted = true;
        awaitTasksQuietly(tasks);
        throw t;
      }
    }

    // Drains all pending futures after a primary failure. Terminates because
    // SynchronizedTaskCollection.await() removes each batch of futures before awaiting (and
    // ThreadingModule.awaitFutures() waits for the rest of a failing batch in finally), so each
    // failing future is observed at most once.
    private void awaitTasksQuietly(SynchronizedTaskCollection<?> tasksToDrain) {
      while (true) {
        try {
          tasksToDrain.await();
          return;
        } catch (ExecutionException | RuntimeException ignored) {
          // Ignore secondary exceptions while draining background tasks after a primary failure.
        }
      }
    }

    DexApplicationReadFlags getDexApplicationReadFlags() {
      if (options.partialSubCompilationConfiguration != null) {
        return options.partialSubCompilationConfiguration.getFlags();
      }
      return readFlagsBuilder
          .setHasReadProgramClassFromDex(hasReadProgramResourceFromDex)
          .setHasReadProgramClassFromCf(hasReadProgramResourceFromCf)
          .build();
    }

    List<KeepDeclaration> getKeepDeclarations() {
      return application.getKeepDeclarations();
    }

    private ParsedDexInput parseDexInputHeader(ProgramResource input)
        throws IOException, ResourceException {
      DexReader dexReader = new DexReader(input);
      return new ParsedDexInput(
          dexReader,
          dexReader.getDexVersion().isContainerDex()
              ? DexParser.getDexParsersForContainerFormat(dexReader, options)
              : Collections.singletonList(new DexParser<>(dexReader, PROGRAM, options)));
    }

    private void readDexSources(List<ProgramResource> dexSources)
        throws IOException, ResourceException, ExecutionException {
      if (dexSources.isEmpty()) {
        return;
      }
      // Read and parse DEX headers in parallel.
      TaskCollection<ParsedDexInput> headerTasks =
          new TaskCollection<>(options, executorService, dexSources.size());
      List<ParsedDexInput> parsedInputs;
      try {
        for (ProgramResource input : dexSources) {
          headerTasks.submit(() -> parseDexInputHeader(input));
        }
        parsedInputs = headerTasks.awaitWithResults();
      } catch (ExecutionException e) {
        // Preserve the checked exceptions thrown when reading inputs sequentially.
        if (e.getCause() instanceof IOException) {
          throw (IOException) e.getCause();
        }
        if (e.getCause() instanceof ResourceException) {
          throw (ResourceException) e.getCause();
        }
        throw e;
      }

      AndroidApiLevel computedMinApiLevel = options.getMinApiLevel();
      if (options.passthroughDexCode) {
        for (ParsedDexInput parsedInput : parsedInputs) {
          DexReader dexReader = parsedInput.dexReader;
          if (!options.getTestingOptions().forceDexContainerFormat) {
            computedMinApiLevel = validateOrComputeMinApiLevel(computedMinApiLevel, dexReader);
          } else {
            // Allow forcing DEX container format independent of min API level.
            assert dexReader.getDexVersion().isGreaterThanOrEqualTo(DexVersion.V41);
          }
        }
      }

      options.setMinApiLevel(computedMinApiLevel);
      ApplicationReaderMap applicationReaderMap =
          options.skipReadingDexCode ? null : ApplicationReaderMap.getInstance(options);
      for (ParsedDexInput parsedInput : parsedInputs) {
        // Sections of a V41 container share one DexReader, so process them in a single task.
        List<DexParser<DexProgramClass>> parsers = parsedInput.parsers;
        tasks.submit(
            () -> {
              // The last container section owns the string table shared by the other sections,
              // so populate it first.
              for (int i = parsers.size() - 1; i >= 0; i--) {
                parsers.get(i).populateIndexTables();
              }
              if (applicationReaderMap != null) {
                for (DexParser<DexProgramClass> dexParser : parsers) {
                  dexParser.addClassDefsTo(programClasses, applicationReaderMap);
                }
              }
            });
      }
    }

    private boolean includeAnnotationClass(DexProgramClass clazz) {
      if (!options.pruneNonVissibleAnnotationClasses) {
        return true;
      }
      DexAnnotation retentionAnnotation =
          clazz.annotations().getFirstMatching(factory.retentionType);
      // Default is CLASS retention, read if retained.
      if (retentionAnnotation == null) {
        return DexAnnotation.retainCompileTimeAnnotation(clazz.getType(), application.options);
      }
      // Otherwise only read runtime visible annotations.
      return retentionAnnotation.annotation.toString().contains("RUNTIME");
    }

    void readSources() throws IOException, ResourceException, ExecutionException {
      List<ProgramResource> dexResources = new ArrayList<>();
      try (Timing t0 = timing.begin("Compute all program resources")) {
        JarClassFileReader<DexProgramClass> cfReader =
            new JarClassFileReader<>(
                application,
                clazz -> {
                  if (clazz.isAnnotation() && !includeAnnotationClass(clazz)) {
                    return;
                  }
                  programClasses.add(clazz);
                },
                PROGRAM);
        List<ProgramResourceProvider> providers = new ArrayList<>();
        for (ProgramResourceProvider provider : inputApp.getProgramResourceProviders()) {
          if (provider instanceof InternalProgramClassProvider) {
            // Already holds parsed classes in memory; avoid scheduling a worker task for it.
            try (Timing t1 =
                timing.begin(provider, ApplicationReader::getProcessProviderTimingTitle)) {
              programClasses.addAll(((InternalProgramClassProvider) provider).getClasses());
            }
          } else {
            providers.add(provider);
          }
        }
        if (providers.size() > 1
            && !options.getThreadingModule().isSingleThreaded()
            && tasks.getNumberOfThreadsOrDefault(1) > 1) {
          // Read providers in parallel to overlap I/O and archive decompression while feeding CF
          // parse tasks into `tasks`, then merge in input order so DEX resource ordering,
          // legacy-provider warnings, and provider-level error reporting remain deterministic.
          List<ProviderReadResult> results = readProvidersConcurrently(providers, cfReader);
          for (int i = 0; i < providers.size(); i++) {
            ProviderReadResult result = results.get(i);
            if (result.isLegacyProvider) {
              reportLegacyProgramResourceProvider(providers.get(i));
            }
            hasReadProgramResourceFromCf |= result.hasReadProgramResourceFromCf;
            dexResources.addAll(result.dexResources);
            result.rethrowFailure();
          }
        } else {
          for (ProgramResourceProvider provider : providers) {
            try (Timing t1 =
                timing.begin(provider, ApplicationReader::getProcessProviderTimingTitle)) {
              ProgramResourceProviderUtils.forEachProgramResourceCompat(
                  provider,
                  resource ->
                      hasReadProgramResourceFromCf |=
                          acceptProgramResource(resource, cfReader, dexResources),
                  this::reportLegacyProgramResourceProvider);
            }
          }
        }
        hasReadProgramResourceFromDex = !dexResources.isEmpty();
      }
      readDexSources(dexResources);
    }

    private List<ProviderReadResult> readProvidersConcurrently(
        List<ProgramResourceProvider> providers, JarClassFileReader<DexProgramClass> cfReader)
        throws ExecutionException {
      SynchronizedTaskCollection<ProviderReadResult> providerTasks =
          new SynchronizedTaskCollection<>(options, executorService);
      try {
        for (ProgramResourceProvider provider : providers) {
          providerTasks.submit(() -> readProviderConcurrently(provider, cfReader));
        }
        return providerTasks.awaitWithResults();
      } catch (Throwable t) {
        aborted = true;
        awaitTasksQuietly(providerTasks);
        throw t;
      }
    }

    private ProviderReadResult readProviderConcurrently(
        ProgramResourceProvider provider, JarClassFileReader<DexProgramClass> cfReader) {
      Timing threadTiming =
          timing.createThreadTiming(
              provider, ApplicationReader::getProcessProviderTimingTitle, options);
      ProviderReadResult result = new ProviderReadResult();
      try {
        ProgramResourceProviderUtils.forEachProgramResourceCompat(
            provider,
            resource ->
                result.hasReadProgramResourceFromCf |=
                    acceptProgramResource(resource, cfReader, result.dexResources),
            ignored -> result.isLegacyProvider = true);
      } catch (ResourceException | RuntimeException e) {
        aborted = true;
        result.failure = e;
      } finally {
        threadTiming.end().notifyThreadTimingFinished();
      }
      return result;
    }

    private boolean acceptProgramResource(
        ProgramResource resource,
        JarClassFileReader<DexProgramClass> cfReader,
        List<ProgramResource> dexResources) {
      if (resource.getKind() == ProgramResource.Kind.CF) {
        if (aborted) {
          return true;
        }
        tasks.submitUnchecked(
            () -> {
              if (aborted) {
                return;
              }
              Timing threadTiming = timing.createThreadTiming("Read program resource", options);
              try {
                cfReader.read(resource);
              } finally {
                threadTiming.end().notifyThreadTimingFinished();
              }
            });
        return true;
      } else {
        assert resource.getKind() == ProgramResource.Kind.DEX;
        dexResources.add(resource);
        return false;
      }
    }

    private void reportLegacyProgramResourceProvider(ProgramResourceProvider provider) {
      options.reporter.warning(
          "Program resource provider does not support async parsing: "
              + EnsureNonDexProgramResourceProvider.unwrap(provider).getClass().getName());
    }

    private <T extends DexClass> ClassProvider<T> buildClassProvider(
        ClassKind<T> classKind, List<ClassFileResourceProvider> resourceProviders) {
      return ClassProvider.combine(
          classKind,
          ListUtils.map(
              resourceProviders,
              resourceProvider ->
                  ClassProvider.forClassFileResources(classKind, resourceProvider, application)));
    }

    void acceptClasspathAndLibraryClassCollections(
        Consumer<ClasspathClassCollection> classpathClassCollectionConsumer,
        Consumer<LibraryClassCollection> libraryClassCollectionConsumer) {
      // Create classpath class collection if needed.
      ClassProvider<DexClasspathClass> classpathClassProvider =
          buildClassProvider(CLASSPATH, inputApp.getClasspathResourceProviders());
      if (classpathClassProvider != null) {
        classpathClassCollectionConsumer.accept(
            new ClasspathClassCollection(classpathClassProvider));
      }

      // Create library class collection if needed.
      ClassProvider<DexLibraryClass> libraryClassProvider =
          buildClassProvider(LIBRARY, inputApp.getLibraryResourceProviders());
      if (libraryClassProvider != null) {
        libraryClassCollectionConsumer.accept(new LibraryClassCollection(libraryClassProvider));
      }
    }

    void initializeLazyClassCollection(LazyLoadedDexApplication.Builder builder) {
      acceptClasspathAndLibraryClassCollections(
          builder::setClasspathClassCollection, builder::setLibraryClassCollection);
    }
  }
}
