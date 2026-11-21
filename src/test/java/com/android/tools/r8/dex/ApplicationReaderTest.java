// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.dex;

import static com.android.tools.r8.DiagnosticsMatcher.diagnosticMessage;
import static com.android.tools.r8.DiagnosticsMatcher.diagnosticOrigin;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.instanceOf;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.ArchiveProgramResourceProvider;
import com.android.tools.r8.ProgramResource;
import com.android.tools.r8.ProgramResourceProvider;
import com.android.tools.r8.R8Command.EnsureNonDexProgramResourceProvider;
import com.android.tools.r8.ResourceException;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestDiagnosticMessagesImpl;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.errors.CompilationError;
import com.android.tools.r8.features.FeatureSplitProgramResourceProvider;
import com.android.tools.r8.graph.DexApplication;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.origin.PathOrigin;
import com.android.tools.r8.utils.AbortException;
import com.android.tools.r8.utils.AndroidApp;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.ProgramResourceProviderUtils;
import com.android.tools.r8.utils.Reporter;
import com.android.tools.r8.utils.ThreadUtils;
import com.android.tools.r8.utils.ZipUtils.ZipBuilder;
import com.android.tools.r8.utils.internal.ThrowingConsumer;
import com.android.tools.r8.utils.timing.Timing;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class ApplicationReaderTest extends TestBase {

  static class A {}

  static class B {}

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public ApplicationReaderTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Test
  public void testConcurrentProgramResourceProviders() throws Exception {
    Path jarA = writeClassesToJar(A.class);
    Path jarB = writeClassesToJar(B.class);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      // Base + feature split archives read concurrently, populating feature split types.
      InternalOptions options = new InternalOptions();
      FeatureSplitProgramResourceProvider featureProvider =
          new FeatureSplitProgramResourceProvider(ArchiveProgramResourceProvider.fromArchive(jarB));
      featureProvider.setDexItemFactory(options.itemFactory);
      AndroidApp app =
          AndroidApp.builder()
              .addProgramResourceProvider(
                  new EnsureNonDexProgramResourceProvider(
                      ArchiveProgramResourceProvider.fromArchive(jarA)))
              .addProgramResourceProvider(new EnsureNonDexProgramResourceProvider(featureProvider))
              .build();
      DexApplication dexApp =
          new ApplicationReader(app, options, Timing.empty()).readDirect(executor);
      assertEquals(2, dexApp.classes().size());
      assertEquals(1, featureProvider.getTypes().size());

      // Custom streaming and legacy providers are read concurrently, and the legacy warning is
      // still reported.
      ProgramResource resourceA =
          ProgramResource.fromBytes(
              Origin.unknown(), ProgramResource.Kind.CF, ToolHelper.getClassAsBytes(A.class), null);
      ProgramResource resourceB =
          ProgramResource.fromBytes(
              Origin.unknown(), ProgramResource.Kind.CF, ToolHelper.getClassAsBytes(B.class), null);
      CountDownLatch bothStarted = new CountDownLatch(2);
      ProgramResourceProvider streamingProvider =
          createStreamingProvider(
              consumer -> {
                bothStarted.countDown();
                awaitLatch(bothStarted);
                consumer.accept(resourceA);
              });
      ProgramResourceProvider legacyProvider =
          () -> {
            bothStarted.countDown();
            awaitLatch(bothStarted);
            return Collections.singletonList(resourceB);
          };
      AndroidApp customApp =
          AndroidApp.builder()
              .addProgramResourceProvider(streamingProvider)
              .addProgramResourceProvider(legacyProvider)
              .build();
      TestDiagnosticMessagesImpl customDiagnostics = new TestDiagnosticMessagesImpl();
      InternalOptions customOptions =
          new InternalOptions(new DexItemFactory(), new Reporter(customDiagnostics));
      DexApplication customDexApp =
          new ApplicationReader(customApp, customOptions, Timing.empty()).readDirect(executor);
      assertEquals(2, customDexApp.classes().size());
      customDiagnostics
          .assertOnlyWarnings()
          .assertWarningsMatch(diagnosticMessage(containsString("does not support async parsing")));

      // Verify ResourceException errors are reported in provider order when reading concurrently,
      // and warnings from later legacy providers are not emitted after an earlier failure.
      Path missing1 = temp.newFolder().toPath().resolve("missing1.jar");
      Path missing2 = temp.newFolder().toPath().resolve("missing2.jar");
      AndroidApp failingApp =
          AndroidApp.builder()
              .addProgramResourceProvider(ArchiveProgramResourceProvider.fromArchive(missing1))
              .addProgramResourceProvider(ArchiveProgramResourceProvider.fromArchive(missing2))
              .addProgramResourceProvider(Collections::emptyList)
              .build();
      TestDiagnosticMessagesImpl diagnostics = new TestDiagnosticMessagesImpl();
      InternalOptions failingOptions =
          new InternalOptions(new DexItemFactory(), new Reporter(diagnostics));
      assertThrows(
          AbortException.class,
          () ->
              new ApplicationReader(failingApp, failingOptions, Timing.empty())
                  .readDirect(executor));
      diagnostics.assertOnlyErrors().assertErrorsMatch(diagnosticOrigin(new PathOrigin(missing1)));

      // Verify RuntimeException (CompilationError) from a mixed CF+DEX archive rethrows cleanly
      // only after draining an in-flight CF task from another provider.
      Path mixedJar =
          ZipBuilder.builder(temp.newFolder().toPath().resolve("mixed.jar"))
              .addBytes("A.class", ToolHelper.getClassAsBytes(A.class))
              .addBytes("classes.dex", new byte[] {0})
              .build();
      CountDownLatch cfTaskStarted = new CountDownLatch(1);
      CountDownLatch failingProviderDone = new CountDownLatch(1);
      CountDownLatch releaseCfTask = new CountDownLatch(1);
      AtomicBoolean cfTaskFinished = new AtomicBoolean();
      ProgramResource blockingResource =
          new ProgramResource() {
            @Override
            public Origin getOrigin() {
              return Origin.unknown();
            }

            @Override
            public Kind getKind() {
              return Kind.CF;
            }

            @Override
            public InputStream getByteStream() throws ResourceException {
              cfTaskStarted.countDown();
              awaitLatch(releaseCfTask);
              cfTaskFinished.set(true);
              return resourceB.getByteStream();
            }

            @Override
            public Set<String> getClassDescriptors() {
              return null;
            }
          };
      // Return immediately after emitting blockingResource so its CF parse task can run on the
      // 2-thread executor while failingProvider waits for it to start.
      ProgramResourceProvider blockingProvider =
          ProgramResourceProviderUtils.createSingleResourceProvider(blockingResource);
      ProgramResourceProvider failingProvider =
          createStreamingProvider(
              consumer -> {
                try {
                  awaitLatch(cfTaskStarted);
                  ArchiveProgramResourceProvider.fromArchive(mixedJar)
                      .getProgramResources(consumer);
                } finally {
                  failingProviderDone.countDown();
                }
              });
      AndroidApp mixedApp =
          AndroidApp.builder()
              .addProgramResourceProvider(blockingProvider)
              .addProgramResourceProvider(failingProvider)
              .build();
      ExecutorService readerExecutor = Executors.newSingleThreadExecutor();
      try {
        Future<?> readFuture =
            readerExecutor.submit(
                () ->
                    new ApplicationReader(mixedApp, new InternalOptions(), Timing.empty())
                        .readDirect(executor));
        awaitLatch(failingProviderDone);
        // readDirect must stay blocked draining the in-flight CF task until it is released.
        assertThrows(TimeoutException.class, () -> readFuture.get(200, TimeUnit.MILLISECONDS));
        releaseCfTask.countDown();
        ExecutionException thrown =
            assertThrows(ExecutionException.class, () -> readFuture.get(30, TimeUnit.SECONDS));
        assertThat(thrown.getCause(), instanceOf(CompilationError.class));
        assertTrue(cfTaskFinished.get());
      } finally {
        releaseCfTask.countDown();
        readerExecutor.shutdownNow();
      }
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  public void testCorruptClassFileEndsThreadTiming() throws Exception {
    AndroidApp app =
        AndroidApp.builder().addClassProgramData(new byte[] {0}, Origin.unknown()).build();
    InternalOptions options = new InternalOptions();
    options.perfettoTraceDumpFile =
        temp.newFolder().toPath().resolve("trace.perfetto-trace").toString();
    // Pass null executor so PerfettoTiming's memory tracker does not occupy the single worker.
    Timing timing = Timing.createRoot("test", options, null);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try {
      RuntimeException thrown =
          assertThrows(
              RuntimeException.class,
              () -> new ApplicationReader(app, options, timing).readDirect(executor));
      assertThat(thrown.getCause(), instanceOf(ExecutionException.class));
      assertThat(thrown.getCause().getCause(), instanceOf(CompilationError.class));
      // Reusing the same worker thread asserts that its Perfetto timing stack is empty.
      executor
          .submit(
              () -> timing.createThreadTiming("after", options).end().notifyThreadTimingFinished())
          .get();
    } finally {
      executor.shutdownNow();
      timing.endAll().report();
    }
  }

  @Test
  public void testFailingProviderEndsTiming() throws Exception {
    Path missing = temp.newFolder().toPath().resolve("missing.jar");
    AndroidApp app =
        AndroidApp.builder()
            .addProgramResourceProvider(ArchiveProgramResourceProvider.fromArchive(missing))
            .addProgramResourceProvider(ArchiveProgramResourceProvider.fromArchive(missing))
            .build();
    // Exercise both the sequential (1-thread) and concurrent (2-thread) provider-reading paths.
    for (int threads : new int[] {1, 2}) {
      InternalOptions options =
          new InternalOptions(new DexItemFactory(), new Reporter(new TestDiagnosticMessagesImpl()));
      options.perfettoTraceDumpFile =
          temp.newFolder().toPath().resolve("trace.perfetto-trace").toString();
      // Pass null executor so PerfettoTiming's memory tracker does not occupy a worker thread.
      Timing timing = Timing.createRoot("test", options, null);
      ExecutorService executor = Executors.newFixedThreadPool(threads);
      try {
        assertThrows(
            AbortException.class,
            () -> new ApplicationReader(app, options, timing).readDirect(executor));
      } finally {
        executor.shutdownNow();
      }
      // report() ends only the root slice and asserts the main-thread timing stack is empty.
      timing.report();
    }
  }

  @Test
  public void testGetNumberOfThreadsOrDefault() {
    assertThreadCount(2, Executors.newWorkStealingPool(2));
    assertThreadCount(1, Executors.newWorkStealingPool(1));
    assertThreadCount(2, Executors.newFixedThreadPool(2));
    assertThreadCount(1, Executors.newFixedThreadPool(1));
    assertThreadCount(1, Executors.newScheduledThreadPool(1));
    assertThreadCount(-1, Executors.newSingleThreadExecutor());
    assertThreadCount(-1, Executors.newCachedThreadPool());
  }

  private static ProgramResourceProvider createStreamingProvider(
      ThrowingConsumer<Consumer<ProgramResource>, ResourceException> provider) {
    return new ProgramResourceProvider() {
      @Override
      public Collection<ProgramResource> getProgramResources() {
        throw new AssertionError("Expected streaming getProgramResources to be called");
      }

      @Override
      public void getProgramResources(Consumer<ProgramResource> consumer) throws ResourceException {
        provider.accept(consumer);
      }
    };
  }

  private static void awaitLatch(CountDownLatch latch) {
    try {
      assertTrue(latch.await(30, TimeUnit.SECONDS));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  private static void assertThreadCount(int expected, ExecutorService executor) {
    try {
      assertEquals(expected, ThreadUtils.getNumberOfThreadsOrDefault(executor, -1));
    } finally {
      executor.shutdownNow();
    }
  }
}
