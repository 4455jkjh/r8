// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.naming;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import com.android.tools.r8.BaseCompilerCommandUtils;
import com.android.tools.r8.CompilationFailedException;
import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.DexIndexedConsumer;
import com.android.tools.r8.DiagnosticsHandler;
import com.android.tools.r8.MapConsumer;
import com.android.tools.r8.MapIdEnvironment;
import com.android.tools.r8.MapIdProvider;
import com.android.tools.r8.OutputMode;
import com.android.tools.r8.R8;
import com.android.tools.r8.R8Command;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestDiagnosticMessagesImpl;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.naming.ProguardMapChecker.VerifyMappingFileHashResult;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.google.common.base.Strings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public final class ProguardMapDirectFileWriteTest extends TestBase {

  private Path sampleProgramJar;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public ProguardMapDirectFileWriteTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Before
  public void setUp() throws IOException {
    sampleProgramJar = writeClassesToJar(SampleMain.class, SampleHelper.class);
  }

  @Test
  public void setProguardMapOutputPath_matchesStreamingConsumerOutput() throws Exception {
    Path directMapPath = temp.newFolder().toPath().resolve("direct.map");
    CapturingMapConsumer streamingConsumer = new CapturingMapConsumer();

    R8.run(newR8CommandBuilder().setProguardMapOutputPath(directMapPath).build());
    R8.run(newR8CommandBuilder().setProguardMapConsumer(streamingConsumer).build());

    String directMap = readUtf8(directMapPath);
    assertEquals(streamingConsumer.getContent(), directMap);
    assertValidMapHash(directMap);
  }

  @Test
  public void setProguardMapOutputPath_suppliesComputedMapIdAndHashToSourceFileProvider()
      throws Exception {
    Path directMapPath = temp.newFolder().toPath().resolve("direct.map");
    AtomicReference<String> providedMapId = new AtomicReference<>();
    AtomicReference<String> providedMapHash = new AtomicReference<>();

    R8.run(
        newR8CommandBuilder()
            .setProguardMapOutputPath(directMapPath)
            .setSourceFileProvider(
                env -> {
                  providedMapId.set(env.getMapId());
                  providedMapHash.set(env.getMapHash());
                  return "SourceFile";
                })
            .build());

    assertNotNull("Expected SourceFileProvider to receive mapId", providedMapId.get());
    assertEquals(providedMapHash.get(), providedMapId.get());
    String directMap = readUtf8(directMapPath);
    assertThat(directMap, containsString("# pg_map_id: " + providedMapId.get() + "\n"));
    assertThat(directMap, containsString("# pg_map_hash: SHA-256 " + providedMapHash.get() + "\n"));
  }

  @Test
  public void setProguardMapOutputPath_missingParentDirs_createsParentDirsAndWritesMap()
      throws Exception {
    Path nestedMapPath = temp.newFolder().toPath().resolve("missing/nested/direct.map");

    R8.run(newR8CommandBuilder().setProguardMapOutputPath(nestedMapPath).build());

    assertTrue("Expected mapping file to be created", Files.isRegularFile(nestedMapPath));
    assertValidMapHash(readUtf8(nestedMapPath));
  }

  @Test
  public void fileConsumer_defaultUtf8_matchesStreamingConsumerOutput() throws Exception {
    Path fileConsumerMapPath = temp.newFolder().toPath().resolve("file_consumer.map");
    CapturingMapConsumer streamingConsumer = new CapturingMapConsumer();

    R8.run(
        newR8CommandBuilder()
            .setProguardMapConsumer(new MapConsumer.FileConsumer(fileConsumerMapPath))
            .build());
    R8.run(newR8CommandBuilder().setProguardMapConsumer(streamingConsumer).build());

    assertEquals(streamingConsumer.getContent(), readUtf8(fileConsumerMapPath));
  }

  @Test
  public void
      d8Compose_existingPreambleContainingSixtyFourZeros_preservesPreambleAndMatchesStreamingConsumer()
          throws Exception {
    // Given a DEX archive and an input mapping file whose preamble contains 64 zeros.
    Path tempDir = temp.newFolder().toPath();
    Path r8Dex = tempDir.resolve("r8_out.zip");
    Path r8Map = tempDir.resolve("r8.map");
    R8.run(
        newR8CommandBuilder()
            .setOutput(r8Dex, OutputMode.DexIndexed)
            .setProguardMapOutputPath(r8Map)
            .build());
    String customPreambleLine = "# custom_metadata: " + Strings.repeat("0", 64) + "\n";
    Path inputMapWithCustomPreamble = tempDir.resolve("input_with_zeros.map");
    Files.write(
        inputMapWithCustomPreamble,
        (customPreambleLine + readUtf8(r8Map)).getBytes(StandardCharsets.UTF_8));
    Path d8DirectMap = tempDir.resolve("d8_direct.map");
    CapturingMapConsumer d8StreamingConsumer = new CapturingMapConsumer();

    // When D8 composes the mapping via direct file output and via a streaming consumer.
    D8.run(
        newD8CommandBuilder(r8Dex, inputMapWithCustomPreamble)
            .setProguardMapOutputPath(d8DirectMap)
            .build());
    D8.run(
        newD8CommandBuilder(r8Dex, inputMapWithCustomPreamble)
            .setProguardMapConsumer(d8StreamingConsumer)
            .build());

    // Then the direct file output preserves the custom preamble and matches streaming output.
    String directMap = readUtf8(d8DirectMap);
    assertEquals(d8StreamingConsumer.getContent(), directMap);
    assertThat(directMap, containsString(customPreambleLine));
  }

  @Test
  public void fileConsumer_withForwardingConsumer_writesFileAndForwardsContentAndMapId()
      throws Exception {
    Path forwardedPath = temp.newFolder().toPath().resolve("forwarded.map");
    CapturingMapConsumer innerConsumer = new CapturingMapConsumer();

    R8.run(
        newR8CommandBuilder()
            .setProguardMapConsumer(new MapConsumer.FileConsumer(forwardedPath, innerConsumer))
            .build());

    String diskContent = readUtf8(forwardedPath);
    assertEquals(innerConsumer.getContent(), diskContent);
    assertNotNull("Expected inner consumer to receive mapId", innerConsumer.getMapId());
    assertThat(diskContent, containsString("# pg_map_id: " + innerConsumer.getMapId() + "\n"));
  }

  @Test
  public void fileConsumer_subclass_invokesOverriddenFinished() throws Exception {
    Path mapPath = temp.newFolder().toPath().resolve("subclass.map");
    AtomicBoolean finishedCalled = new AtomicBoolean(false);
    MapConsumer.FileConsumer subclassConsumer =
        new MapConsumer.FileConsumer(mapPath) {
          @Override
          public void finished(DiagnosticsHandler handler) {
            super.finished(handler);
            finishedCalled.set(true);
          }
        };

    R8.run(newR8CommandBuilder().setProguardMapConsumer(subclassConsumer).build());

    assertTrue("Expected subclass finished() to be invoked", finishedCalled.get());
    assertValidMapHash(readUtf8(mapPath));
  }

  @Test
  public void setProguardMapOutputPath_withCustomMapIdProvider_writesCustomMapIdAndValidHash()
      throws Exception {
    Path customIdPath = temp.newFolder().toPath().resolve("custom_id.map");

    R8.run(
        newR8CommandBuilder()
            .setProguardMapOutputPath(customIdPath)
            .setMapIdProvider(env -> "custom-id")
            .build());

    String customIdContent = readUtf8(customIdPath);
    assertThat(customIdContent, containsString("# pg_map_id: custom-id\n"));
    assertValidMapHash(customIdContent);
  }

  @Test
  public void setProguardMapOutputPath_withFixedLengthMapIdProvider_matchesStreamingConsumer()
      throws Exception {
    Path fixedIdPath = temp.newFolder().toPath().resolve("fixed_id.map");
    CapturingMapConsumer streamingConsumer = new CapturingMapConsumer();
    MapIdProvider fixedLengthProvider =
        new MapIdProvider() {
          @Override
          public String get(MapIdEnvironment environment) {
            return environment.getMapHash().substring(0, 7);
          }

          @Override
          public int length() {
            return 7;
          }
        };

    R8.run(
        newR8CommandBuilder()
            .setProguardMapOutputPath(fixedIdPath)
            .setMapIdProvider(fixedLengthProvider)
            .build());
    R8.run(
        newR8CommandBuilder()
            .setProguardMapConsumer(streamingConsumer)
            .setMapIdProvider(fixedLengthProvider)
            .build());

    String directMap = readUtf8(fixedIdPath);
    assertEquals(streamingConsumer.getContent(), directMap);
    assertValidMapHash(directMap);
  }

  @Test
  public void
      setProguardMapOutputPath_withFixedLengthMapIdProviderMismatchedLength_failsWithCompilationError()
          throws Exception {
    Path mismatchedPath = temp.newFolder().toPath().resolve("mismatched_id.map");
    TestDiagnosticMessagesImpl diagnostics = new TestDiagnosticMessagesImpl();
    MapIdProvider mismatchedProvider =
        new MapIdProvider() {
          @Override
          public String get(MapIdEnvironment environment) {
            return "longer-than-seven";
          }

          @Override
          public int length() {
            return 7;
          }
        };
    R8Command command =
        newR8CommandBuilder(diagnostics)
            .setProguardMapOutputPath(mismatchedPath)
            .setMapIdProvider(mismatchedProvider)
            .build();

    assertThrows(CompilationFailedException.class, () -> R8.run(command));
    diagnostics.assertOnlyErrors().assertErrorsCount(1);
  }

  @Test
  public void fileConsumer_utf16BeEncoding_writesValidUtf16BeMapFile() throws Exception {
    Path utf16Path = temp.newFolder().toPath().resolve("utf16.map");
    MapConsumer.FileConsumer utf16Consumer = new MapConsumer.FileConsumer(utf16Path);
    utf16Consumer.setEncoding(StandardCharsets.UTF_16BE);

    R8.run(newR8CommandBuilder().setProguardMapConsumer(utf16Consumer).build());

    String utf16Content = new String(Files.readAllBytes(utf16Path), StandardCharsets.UTF_16BE);
    assertValidMapHash(utf16Content);
  }

  @Test
  public void setProguardMapOutputPath_nonRegularFile_completesWithoutError() throws Exception {
    Path devNull = Paths.get("/dev/null");
    assumeTrue("Requires /dev/null", Files.exists(devNull) && !Files.isRegularFile(devNull));
    R8Command command = newR8CommandBuilder().setProguardMapOutputPath(devNull).build();

    R8.run(command);
  }

  @Test
  public void
      setProguardMapOutputPath_uncreatableParentDirectory_throwsCompilationFailedExceptionAndReportsError()
          throws Exception {
    Path uncreatableMap = temp.newFile("not_a_dir").toPath().resolve("out.map");
    TestDiagnosticMessagesImpl diagnostics = new TestDiagnosticMessagesImpl();
    R8Command command =
        newR8CommandBuilder(diagnostics).setProguardMapOutputPath(uncreatableMap).build();

    assertThrows(CompilationFailedException.class, () -> R8.run(command));
    diagnostics.assertOnlyErrors().assertErrorsCount(1);
  }

  @Test
  public void getSingleUtf8OutputPath_unwrappedUtf8FileConsumer_returnsOutputPath() {
    assumeFalse("Internal utility API is shrunk in r8lib", ToolHelper.isTestingR8Lib());
    Path mapPath = Paths.get("out.map");

    Path result =
        BaseCompilerCommandUtils.getSingleUtf8OutputPath(new MapConsumer.FileConsumer(mapPath));

    assertEquals(mapPath, result);
  }

  @Test
  public void getSingleUtf8OutputPath_nonUtf8FileConsumer_returnsNull() {
    assumeFalse("Internal utility API is shrunk in r8lib", ToolHelper.isTestingR8Lib());
    MapConsumer.FileConsumer utf16Consumer = new MapConsumer.FileConsumer(Paths.get("out.map"));
    utf16Consumer.setEncoding(StandardCharsets.UTF_16BE);

    assertNull(BaseCompilerCommandUtils.getSingleUtf8OutputPath(utf16Consumer));
  }

  @Test
  public void getSingleUtf8OutputPath_forwardingFileConsumer_returnsNull() {
    assumeFalse("Internal utility API is shrunk in r8lib", ToolHelper.isTestingR8Lib());
    MapConsumer forwardingConsumer =
        new MapConsumer.FileConsumer(Paths.get("out.map"), new CapturingMapConsumer());

    assertNull(BaseCompilerCommandUtils.getSingleUtf8OutputPath(forwardingConsumer));
  }

  @Test
  public void getSingleUtf8OutputPath_subclassedFileConsumer_returnsNull() {
    assumeFalse("Internal utility API is shrunk in r8lib", ToolHelper.isTestingR8Lib());
    MapConsumer subclassConsumer = new MapConsumer.FileConsumer(Paths.get("out.map")) {};

    assertNull(BaseCompilerCommandUtils.getSingleUtf8OutputPath(subclassConsumer));
  }

  @Test
  public void getSingleUtf8OutputPath_nonFileMapConsumer_returnsNull() {
    assumeFalse("Internal utility API is shrunk in r8lib", ToolHelper.isTestingR8Lib());

    assertNull(BaseCompilerCommandUtils.getSingleUtf8OutputPath(new CapturingMapConsumer()));
  }

  @Test
  public void getSingleUtf8OutputPath_nullConsumer_returnsNull() {
    assumeFalse("Internal utility API is shrunk in r8lib", ToolHelper.isTestingR8Lib());

    assertNull(BaseCompilerCommandUtils.getSingleUtf8OutputPath(null));
  }

  private R8Command.Builder newR8CommandBuilder() {
    return configureR8Command(R8Command.builder());
  }

  private R8Command.Builder newR8CommandBuilder(DiagnosticsHandler handler) {
    return configureR8Command(R8Command.builder(handler));
  }

  private R8Command.Builder configureR8Command(R8Command.Builder builder) {
    return builder
        .addProgramFiles(sampleProgramJar)
        .addLibraryFiles(ToolHelper.getMostRecentAndroidJar())
        .addProguardConfiguration(
            Collections.singletonList(
                keepMainProguardConfiguration(SampleMain.class)
                    + "\n-keepattributes LineNumberTable"),
            Origin.unknown())
        .setMinApiLevel(AndroidApiLevel.L.getMajor())
        .setProgramConsumer(DexIndexedConsumer.emptyConsumer());
  }

  private D8Command.Builder newD8CommandBuilder(Path inputDex, Path inputMap) {
    return D8Command.builder()
        .setMode(CompilationMode.RELEASE)
        .addProgramFiles(inputDex)
        .addLibraryFiles(ToolHelper.getMostRecentAndroidJar())
        .setMinApiLevel(AndroidApiLevel.L.getMajor())
        .setProguardMapInputFile(inputMap)
        .setProgramConsumer(DexIndexedConsumer.emptyConsumer());
  }

  private static String readUtf8(Path path) throws IOException {
    return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
  }

  private static void assertValidMapHash(String mapContent) {
    VerifyMappingFileHashResult result = ProguardMapChecker.validateProguardMapHash(mapContent);
    if (!result.isOk()) {
      fail("Expected valid pg_map_hash, got: " + result.getMessage());
    }
  }

  private static final class CapturingMapConsumer implements MapConsumer {

    private final StringBuilder content = new StringBuilder();
    private String mapId;

    @Override
    public void accept(String string, DiagnosticsHandler handler) {
      content.append(string);
    }

    @Override
    public void acceptMapId(String mapId) {
      this.mapId = mapId;
    }

    String getContent() {
      return content.toString();
    }

    String getMapId() {
      return mapId;
    }
  }

  static class SampleHelper {
    static String format(String prefix, int value) {
      return prefix + ":" + value;
    }
  }

  static class SampleMain {
    public static void main(String[] args) {
      System.out.println(SampleHelper.format("count", args.length));
    }
  }
}
