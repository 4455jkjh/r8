// Copyright (c) 2017, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.naming;

import com.android.tools.r8.BaseCompilerCommandUtils;
import com.android.tools.r8.MapIdEnvironment;
import com.android.tools.r8.MapIdProvider;
import com.android.tools.r8.dex.Marker.Tool;
import com.android.tools.r8.errors.CompilationError;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.origin.PathOrigin;
import com.android.tools.r8.utils.ExceptionDiagnostic;
import com.android.tools.r8.utils.ExceptionUtils;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.Reporter;
import com.android.tools.r8.utils.internal.ChainableStringConsumer;
import com.android.tools.r8.utils.internal.ListUtils;
import com.android.tools.r8.utils.internal.StringUtils;
import com.android.tools.r8.utils.internal.exceptions.Unreachable;
import com.android.tools.r8.utils.internal.threads.Awaitable;
import com.android.tools.r8.utils.threads.AwaitableFuture;
import com.android.tools.r8.utils.threads.AwaitableFutureValue;
import com.android.tools.r8.utils.threads.AwaitableFutures;
import com.android.tools.r8.utils.timing.Timing;
import com.google.common.base.Strings;
import com.google.common.hash.Hasher;
import com.google.common.hash.Hashing;
import com.google.common.hash.HashingOutputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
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

    private ProguardMapId(String id, String hash) {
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
  private final Tool compiler;

  private ProguardMapSupplier(ClassNameMapper classNameMapper, Tool tool, InternalOptions options) {
    assert classNameMapper != null;
    this.classNameMapper = classNameMapper.sorted();
    // TODO(b/217111432): Validate Proguard using ProguardMapChecker without building the entire
    //  Proguard map in memory.
    this.consumer = options.mapConsumer;
    this.options = options;
    this.reporter = options.reporter;
    this.compiler = tool;
  }

  public static ProguardMapSupplier create(
      ClassNameMapper classNameMapper, InternalOptions options) {
    assert options.tool != null;
    return new ProguardMapSupplier(classNameMapper, options.tool, options);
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
    return ProguardMapMarkerInfo.builder()
        .setCompilerName(compiler.name())
        .setProguardMapId(proguardMapId)
        .setGeneratingDex(options.isGeneratingDex())
        .setApiLevel(options.getMinApiLevel())
        .setMapVersion(options.getMapFileVersion())
        .build();
  }

  private Path getSingleUtf8RegularFileOutputPath() {
    if (options.mapIdProvider != null && options.mapIdProvider.length() < 0) {
      return null;
    }
    Path path = consumer.getSingleUtf8OutputPath();
    return path != null && (!Files.exists(path) || Files.isRegularFile(path)) ? path : null;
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
    int idLength =
        options.mapIdProvider != null ? options.mapIdProvider.length() : PG_MAP_ID_LENGTH;
    String placeholderIdValue = Strings.repeat("0", idLength);
    String placeholderHash = Strings.repeat("0", PG_MAP_ID_LENGTH);
    ProguardMapId placeholderId = new ProguardMapId(placeholderIdValue, placeholderHash);
    byte[] placeholderMarker = encodeMarkerPreamble(placeholderId);
    byte[] existingPreamble =
        StringUtils.unixLines(classNameMapper.getPreamble()).getBytes(StandardCharsets.UTF_8);
    try {
      return writeAndPatchMapFile(outputPath, placeholderMarker, existingPreamble);
    } catch (IOException e) {
      reporter.error(new ExceptionDiagnostic(e, new PathOrigin(outputPath)));
      reporter.failIfPendingErrors();
      // Only reachable if a DiagnosticsHandler downgrades the error.
      return placeholderId;
    }
  }

  private ProguardMapId writeAndPatchMapFile(
      Path outputPath, byte[] placeholderMarker, byte[] existingPreamble) throws IOException {
    Path parent = outputPath.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try (SeekableByteChannel channel =
        Files.newByteChannel(
            outputPath,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING)) {
      OutputStream bufferedOut =
          new BufferedOutputStream(
              Channels.newOutputStream(channel),
              BaseCompilerCommandUtils.getFileConsumerOutputBufferSize());
      bufferedOut.write(placeholderMarker);
      bufferedOut.write(existingPreamble);
      String hash = writeAndHashClassMappings(bufferedOut);
      bufferedOut.flush();

      ProguardMapId proguardMapId = ProguardMapIdBuilder.buildFromHash(hash, options.mapIdProvider);
      byte[] realMarker = encodeMarkerPreamble(proguardMapId);
      if (realMarker.length != placeholderMarker.length) {
        if (options.mapIdProvider != null) {
          throw new CompilationError(
              "MapIdProvider returned map id with UTF-8 byte length "
                  + proguardMapId.getId().getBytes(StandardCharsets.UTF_8).length
                  + ", expected "
                  + options.mapIdProvider.length());
        }
        throw new Unreachable(
            "Expected marker preamble length "
                + placeholderMarker.length
                + ", got "
                + realMarker.length);
      }
      channel.position(0);
      bufferedOut.write(realMarker);
      bufferedOut.flush();
      return proguardMapId;
    }
  }

  private String writeAndHashClassMappings(OutputStream outputStream) throws IOException {
    HashingOutputStream hashingOut = new HashingOutputStream(Hashing.sha256(), outputStream);
    try {
      classNameMapper.write(
          new ChainableStringConsumer() {
            @Override
            public ChainableStringConsumer accept(String content) {
              try {
                hashingOut.write(content.getBytes(StandardCharsets.UTF_8));
              } catch (IOException e) {
                throw new UncheckedIOException(e);
              }
              return this;
            }
          });
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    return hashingOut.hash().toString();
  }

  private byte[] encodeMarkerPreamble(ProguardMapId proguardMapId) {
    return StringUtils.unixLines(createMarkerInfo(proguardMapId).toPreamble())
        .getBytes(StandardCharsets.UTF_8);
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
