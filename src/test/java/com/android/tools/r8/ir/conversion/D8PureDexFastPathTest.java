// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.conversion;

import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.AssertionsConfiguration;
import com.android.tools.r8.CompilationFailedException;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.codeinspector.InstructionSubject;
import java.nio.file.Path;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

/**
 * Tests the pure-DEX IR conversion fast path in {@link ClassConverter} and {@link
 * PrimaryD8L8IRConverter}.
 */
@RunWith(Parameterized.class)
public class D8PureDexFastPathTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public D8PureDexFastPathTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Test
  public void testNeverMergePrefixesOnFastPath() throws Exception {
    Path normalDex = preDex(transformer(Simple.class).transform());
    Path jDollarCodedDex =
        preDex(transformer(Simple.class).setClassDescriptor("Lj$/Foo;").transform());
    Path jDollarAbstractDex =
        preDex(transformer(AbstractOnly.class).setClassDescriptor("Lj$/AbstractOnly;").transform());

    // Merging coded j$ and non-java classes triggers a CompilationError on the fast path.
    assertThrows(
        CompilationFailedException.class,
        () ->
            testForD8(Backend.DEX)
                .addProgramFiles(normalDex, jDollarCodedDex)
                .setMinApi(AndroidApiLevel.O)
                .compileWithExpectedDiagnostics(
                    diagnostics ->
                        diagnostics.assertErrorMessageThatMatches(
                            containsString("Merging DEX file containing classes with prefix"))));

    // Code-less (abstract) j$ classes do not trigger never-merge checks, matching convertMethod.
    testForD8(Backend.DEX)
        .addProgramFiles(normalDex, jDollarAbstractDex)
        .setMinApi(AndroidApiLevel.O)
        .compile();
  }

  @Test
  public void testReoptimizeDexSdkIntWithFastPath() throws Exception {
    byte[] sdkClassBytes =
        transformer(SdkReader.class)
            .replaceClassDescriptorInMethodInstructions(
                descriptor(VERSION.class), "Landroid/os/Build$VERSION;")
            .transform();

    // Pre-dex at API 1 so the SDK_INT >= 26 branch is preserved in the DEX input.
    Path preDexed =
        testForD8(Backend.DEX)
            .addProgramClassFileData(sdkClassBytes)
            .addProgramClasses(Simple.class)
            .setMinApi(AndroidApiLevel.B)
            .compile()
            .writeToZip();

    CodeInspector inspector =
        testForD8(Backend.DEX)
            .addProgramFiles(preDexed)
            .setMinApi(AndroidApiLevel.O)
            .release()
            .setExperimentalReoptimizeDex(true)
            .compile()
            .inspector();
    // SdkReader.isAtLeastO() must not be fast-pathed: SDK_INT >= 26 at minApi 26 folds the branch.
    ClassSubject sdkReader = inspector.clazz(SdkReader.class);
    assertThat(sdkReader, isPresent());
    assertTrue(
        sdkReader
            .uniqueMethodWithOriginalName("isAtLeastO")
            .streamInstructions()
            .noneMatch(InstructionSubject::isIf));
    // Plain class is fast-pathed and remains intact.
    ClassSubject plain = inspector.clazz(Simple.class);
    assertThat(plain, isPresent());
    assertThat(plain.uniqueMethodWithOriginalName("run"), isPresent());
  }

  @Test
  public void testClasspathNestBridgeSynthesizedOnFastPathedDexClass() throws Exception {
    byte[] hostCf =
        transformer(Host.class)
            .setNest(Host.class, Member.class)
            .setPrivate(Host.class.getDeclaredMethod("secret"))
            .transform();
    byte[] memberCf = transformer(Member.class).setNest(Host.class, Member.class).transform();

    // Pre-dex Host with DEX nest annotations so DexParser reads it as isInANest() == true.
    Path hostDex =
        testForD8(Backend.DEX)
            .addProgramClassFileData(hostCf)
            .addClasspathClassFileData(memberCf)
            .setMinApi(AndroidApiLevel.N)
            .addOptionsModification(options -> options.emitNestAnnotationsInDex = true)
            .compile()
            .writeToZip();

    // Merge pure-DEX Host with CF Member on classpath. D8NestBasedAccessDesugaring synthesizes a
    // CfCode bridge on fast-pathed Host, which must be scheduled and converted to DEX rather than
    // dropped.
    CodeInspector inspector =
        testForD8(Backend.DEX)
            .addProgramFiles(hostDex)
            .addClasspathClassFileData(memberCf)
            .setMinApi(AndroidApiLevel.N)
            .compile()
            .inspector();
    ClassSubject hostSubject = inspector.clazz(Host.class);
    assertThat(hostSubject, isPresent());
    assertTrue(
        "Expected synthesized nest-access bridge on Host, methods: " + hostSubject.allMethods(),
        hostSubject.allMethods().stream().anyMatch(m -> m.getFinalName().contains("Nest")));
  }

  @Test
  public void testForceEnableAssertionsOnPureDexMerge() throws Exception {
    Path preDexed = preDex(transformer(Simple.class).transform());

    Path withFastPath =
        testForD8(Backend.DEX)
            .addProgramFiles(preDexed)
            .setMinApi(AndroidApiLevel.O)
            .addAssertionsConfiguration(AssertionsConfiguration.Builder::enableAllAssertions)
            .compile()
            .writeToZip();
    Path withoutFastPath =
        testForD8(Backend.DEX)
            .addProgramFiles(preDexed)
            .setMinApi(AndroidApiLevel.O)
            .addAssertionsConfiguration(AssertionsConfiguration.Builder::enableAllAssertions)
            .addOptionsModification(options -> options.passthroughDexCode = false)
            .compile()
            .writeToZip();

    assertProgramsEqual(withoutFastPath, withFastPath);
  }

  private Path preDex(byte[]... classBytes) throws Exception {
    return testForD8(Backend.DEX)
        .addProgramClassFileData(classBytes)
        .setMinApi(AndroidApiLevel.O)
        .compile()
        .writeToZip();
  }

  static class Simple {
    static int run() {
      return 1;
    }
  }

  interface AbstractOnly {
    int run();
  }

  static class VERSION {
    static int SDK_INT;
  }

  static class SdkReader {
    static boolean isAtLeastO() {
      return VERSION.SDK_INT >= 26;
    }
  }

  static class Host {
    static int secret() {
      return 42;
    }
  }

  static class Member {
    static int callSecret() {
      return Host.secret();
    }
  }
}
