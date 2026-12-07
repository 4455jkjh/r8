// Copyright (c) 2017, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.naming;

import com.android.tools.r8.MapIdEnvironment;
import com.android.tools.r8.MapIdProvider;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.utils.ExceptionUtils;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.Reporter;
import com.android.tools.r8.utils.internal.ChainableStringConsumer;
import com.android.tools.r8.utils.internal.ListUtils;
import com.android.tools.r8.utils.internal.threads.Awaitable;
import com.android.tools.r8.utils.threads.AwaitableFuture;
import com.android.tools.r8.utils.threads.AwaitableFutureValue;
import com.android.tools.r8.utils.threads.AwaitableFutures;
import com.android.tools.r8.utils.timing.Timing;
import com.google.common.hash.Hasher;
import com.google.common.hash.Hashing;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;

public class ProguardMapSupplier {

  public static class ProguardMapSupplierResult {
    private final AwaitableFutureValue<ProguardMapId> proguardMapId;
    private final Awaitable mapWritten;
    private final Awaitable[] tasksToAwait;

    public static ProguardMapSupplierResult createEmpty() {
      return new ProguardMapSupplierResult(
          AwaitableFutureValue.createCompleted(null), AwaitableFuture.createCompleted());
    }

    public static ProguardMapSupplierResult createFromSingleTask(
        AwaitableFutureValue<ProguardMapId> writeAndHashFuture) {
      return new ProguardMapSupplierResult(writeAndHashFuture);
    }

    private ProguardMapSupplierResult(AwaitableFutureValue<ProguardMapId> writeAndHashFuture) {
      this.proguardMapId = writeAndHashFuture;
      this.mapWritten = writeAndHashFuture;
      this.tasksToAwait = new Awaitable[] {writeAndHashFuture};
    }

    public ProguardMapSupplierResult(
        AwaitableFutureValue<ProguardMapId> proguardMapId, Awaitable mapWritten) {
      this.proguardMapId = proguardMapId;
      this.mapWritten = mapWritten;
      this.tasksToAwait = new Awaitable[] {proguardMapId, mapWritten};
    }

    public AwaitableFutureValue<ProguardMapId> getProguardMapId() {
      return proguardMapId;
    }

    public ProguardMapId awaitProguardMapId() throws ExecutionException {
      return proguardMapId.awaitValue();
    }

    public Awaitable getMapWritten() {
      return mapWritten;
    }

    public void await() throws ExecutionException {
      AwaitableFutures.awaitAll(tasksToAwait);
    }
  }

  public static final int PG_MAP_ID_LENGTH = 64;

  // Hash of the Proguard map (excluding the header up to and including the hash marker).
  public static class ProguardMapId {
    private final String id;
    private final String hash;

    ProguardMapId(String id, String hash) {
      assert id != null;
      assert hash != null;
      this.id = id;
      this.hash = hash;
    }

    /** Id for the map file (user defined or a truncated prefix of the content hash). */
    public String getId() {
      return id;
    }

    /** The actual content hash. */
    public String getHash() {
      return hash;
    }
  }

  private final ClassNameMapper classNameMapper;
  private final InternalOptions options;
  private final InternalMapConsumer consumer;
  private final Reporter reporter;

  private ProguardMapSupplier(ClassNameMapper classNameMapper, InternalOptions options) {
    assert classNameMapper != null;
    assert options.tool != null;
    this.classNameMapper = classNameMapper.sorted();
    // TODO(b/217111432): Validate Proguard using ProguardMapChecker without building the entire
    //  Proguard map in memory.
    this.consumer = options.mapConsumer;
    this.options = options;
    this.reporter = options.reporter;
  }

  public static ProguardMapSupplier create(
      ClassNameMapper classNameMapper, InternalOptions options) {
    return new ProguardMapSupplier(classNameMapper, options);
  }

  public ProguardMapSupplierResult writeProguardMap(
      AppView<?> appView, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    Path directOutputPath = getSingleUtf8RegularFileOutputPath();
    if (directOutputPath != null) {
      return scheduleDirectFileWrite(directOutputPath, appView, executorService, timing);
    }
    try (Timing t0 = timing.begin("Prepare write")) {
      classNameMapper.prepareWrite(appView, executorService);
    }
    AwaitableFutureValue<ProguardMapId> proguardMapIdSupplier =
        computeProguardMapId(appView, executorService, timing);
    AwaitableFuture mapWritten =
        AwaitableFuture.create(
            () -> {
              try (Timing threadTiming =
                  timing.createThreadTiming("Write proguard map to consumer", appView.options())) {
                ProguardMapId proguardMapId =
                    threadTiming.time("Await proguard map id", proguardMapIdSupplier::awaitValue);
                ProguardMapMarkerInfo markerInfo = createMarkerInfo(proguardMapId);

                // Set or compose the marker in the preamble information.
                classNameMapper.setPreamble(
                    ListUtils.concat(markerInfo.toPreamble(), classNameMapper.getPreamble()));

                consumer.accept(reporter, classNameMapper);
                consumer.acceptMapId(proguardMapId.id);
                ExceptionUtils.withConsumeResourceHandler(reporter, this.consumer::finished);
              }
              return null;
            },
            appView.options().getThreadingModule(),
            executorService);
    return new ProguardMapSupplierResult(proguardMapIdSupplier, mapWritten);
  }

  private ProguardMapMarkerInfo createMarkerInfo(ProguardMapId proguardMapId) {
    return createMarkerInfo(proguardMapId, options);
  }

  static ProguardMapMarkerInfo createMarkerInfo(
      ProguardMapId proguardMapId, InternalOptions options) {
    assert options.tool != null;
    return ProguardMapMarkerInfo.builder()
        .setCompilerName(options.tool.name())
        .setProguardMapId(proguardMapId)
        .setGeneratingDex(options.isGeneratingDex())
        .setApiLevel(options.getMinApiLevel())
        .setMapVersion(options.getMapFileVersion())
        .build();
  }

  /**
   * Returns the output path if the configured map consumer writes exclusively to a single regular
   * UTF-8 file and the map id has a known fixed byte length, or {@code null} otherwise.
   */
  public static Path getSingleUtf8RegularFileOutputPath(InternalOptions options) {
    if (options.mapConsumer == null
        || (options.mapIdProvider != null && options.mapIdProvider.length() < 0)) {
      return null;
    }
    Path path = options.mapConsumer.getSingleUtf8OutputPath();
    return path != null && (!Files.exists(path) || Files.isRegularFile(path)) ? path : null;
  }

  private Path getSingleUtf8RegularFileOutputPath() {
    return getSingleUtf8RegularFileOutputPath(options);
  }

  private ProguardMapSupplierResult scheduleDirectFileWrite(
      Path outputPath, AppView<?> appView, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    AwaitableFutureValue<ProguardMapId> writeAndHashFuture =
        AwaitableFutureValue.create(
            () -> {
              try (Timing threadTiming =
                  timing.createThreadTiming(
                      "Write and hash proguard map directly to file", appView.options())) {
                return writeAndHashDirectlyToFile(outputPath);
              }
            },
            appView.options().getThreadingModule(),
            executorService);
    // consumer.finished(reporter) is intentionally omitted on this path: MapConsumer.FileConsumer
    // has no forwarding consumer here, and calling finished() would open and truncate outputPath.
    return ProguardMapSupplierResult.createFromSingleTask(writeAndHashFuture);
  }

  private ProguardMapId writeAndHashDirectlyToFile(Path outputPath) {
    try (DirectFileMapWriter writer =
        DirectFileMapWriter.open(outputPath, options, classNameMapper.getPreamble())) {
      try {
        classNameMapper.write(
            new ChainableStringConsumer() {
              @Override
              public ChainableStringConsumer accept(String content) {
                try {
                  writer.writeString(content);
                } catch (IOException e) {
                  throw new UncheckedIOException(e);
                }
                return this;
              }
            });
      } catch (UncheckedIOException e) {
        throw e.getCause();
      }
      return writer.finish();
    } catch (IOException e) {
      return DirectFileMapWriter.handleIOException(outputPath, options, e);
    }
  }

  private AwaitableFutureValue<ProguardMapId> computeProguardMapId(
      AppView<?> appView, ExecutorService executorService, Timing timing)
      throws ExecutionException {
    return AwaitableFutureValue.create(
        () -> {
          try (Timing threadTiming =
              timing.createThreadTiming("Compute proguard map id", appView.options())) {
            ProguardMapIdBuilder builder = new ProguardMapIdBuilder();
            classNameMapper.write(builder);
            return builder.build(options.mapIdProvider);
          }
        },
        appView.options().getThreadingModule(),
        executorService);
  }

  static class ProguardMapIdBuilder implements ChainableStringConsumer {

    private final Hasher hasher = Hashing.sha256().newHasher();

    private static MapIdProvider getProviderOrDefault(MapIdProvider provider) {
      return provider != null
          ? provider
          : environment -> {
            assert environment.getMapHash().length() == PG_MAP_ID_LENGTH : environment.getMapHash();
            return environment.getMapHash();
          };
    }

    private static MapIdEnvironment getEnvironment(String hash) {
      return new MapIdEnvironment() {
        @Override
        public String getMapHash() {
          return hash;
        }
      };
    }

    @Override
    public ProguardMapIdBuilder accept(String string) {
      hasher.putString(string, StandardCharsets.UTF_8);
      return this;
    }

    public ProguardMapId build(MapIdProvider mapIdProvider) {
      return buildFromHash(hasher.hash().toString(), mapIdProvider);
    }

    static ProguardMapId buildFromHash(String hash, MapIdProvider mapIdProvider) {
      String id = getProviderOrDefault(mapIdProvider).get(getEnvironment(hash));
      return new ProguardMapId(id, hash);
    }
  }
}
