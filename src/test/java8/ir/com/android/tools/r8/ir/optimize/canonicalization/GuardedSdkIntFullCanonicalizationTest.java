// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.optimize.canonicalization;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.graph.AccessFlags;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.google.common.collect.ImmutableList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class GuardedSdkIntFullCanonicalizationTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withDexRuntimesAndAllApiLevels().build();
  }

  @Test
  public void testD8() throws Exception {
    testForD8(parameters)
        .addProgramClassFileData(getTransformedMainClass())
        .addLibraryFiles(parameters.getDefaultAndroidJarAbove(AndroidApiLevel.BAKLAVA))
        .release()
        .compile()
        .addRunClasspathClassFileData(getTransformedRuntimeBuildVersionClass())
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines(getExpectedOutput());
  }

  @Test
  public void testR8() throws Exception {
    testForR8(parameters)
        .addProgramClassFileData(getTransformedMainClass())
        .addKeepMainRule(Main.class)
        .addKeepRules("-assumenosideeffects class android.**, java.** { static <fields>; }")
        .addLibraryFiles(parameters.getDefaultAndroidJarAbove(AndroidApiLevel.BAKLAVA))
        .compile()
        .addRunClasspathClassFileData(getTransformedRuntimeBuildVersionClass())
        .run(parameters.getRuntime(), Main.class)
        .applyIf(
            parameters.getApiLevel().isLessThan(AndroidApiLevel.BAKLAVA),
            // TODO(b/593084631): ConstantCanonicalizer hoists the guarded
            //  Build.VERSION.SDK_INT_FULL read into the entry block when marked side-effect-free,
            //  causing NoSuchFieldError on API < 36. Should succeed with output lines "middle".
            rr -> rr.assertFailureWithErrorThatThrows(NoSuchFieldError.class),
            rr -> rr.assertSuccessWithOutputLines(getExpectedOutput()));
  }

  @Test
  public void testR8WithoutAssumeNoSideEffects() throws Exception {
    testForR8(parameters)
        .addProgramClassFileData(getTransformedMainClass())
        .addKeepMainRule(Main.class)
        .addLibraryFiles(parameters.getDefaultAndroidJarAbove(AndroidApiLevel.BAKLAVA))
        .compile()
        .addRunClasspathClassFileData(getTransformedRuntimeBuildVersionClass())
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines(getExpectedOutput());
  }

  private List<String> getExpectedOutput() {
    if (parameters.getApiLevel().isLessThan(AndroidApiLevel.BAKLAVA)) {
      return ImmutableList.of("middle");
    }
    return ImmutableList.of("branch1", "middle", "branch2");
  }

  private static byte[] getTransformedMainClass() {
    return transformer(Main.class)
        .replaceClassDescriptorInMethodInstructions(
            descriptor(Version.class), "Landroid/os/Build$VERSION;")
        .transform();
  }

  private byte[] getTransformedRuntimeBuildVersionClass() throws NoSuchFieldException {
    if (parameters.getApiLevel().isLessThan(AndroidApiLevel.BAKLAVA)) {
      return transformer(VersionBeforeBaklava.class)
          .setClassDescriptor("Landroid/os/Build$VERSION;")
          .setAccessFlags(
              VersionBeforeBaklava.class.getDeclaredField("SDK_INT"), AccessFlags::setFinal)
          .transform();
    }
    return transformer(Version.class)
        .setClassDescriptor("Landroid/os/Build$VERSION;")
        .setAccessFlags(Version.class.getDeclaredField("SDK_INT"), AccessFlags::setFinal)
        .setAccessFlags(Version.class.getDeclaredField("SDK_INT_FULL"), AccessFlags::setFinal)
        .transform();
  }

  static class Main {

    public static void main(String[] args) {
      if (Version.SDK_INT >= 36 && Version.SDK_INT_FULL >= 3600001) {
        System.out.println("branch1");
      }
      System.out.println("middle");
      if (Version.SDK_INT >= 36 && Version.SDK_INT_FULL >= 3600002) {
        System.out.println("branch2");
      }
    }
  }

  public static class /*android.os.Build$*/ Version {

    public static /*final*/ int SDK_INT = 100;
    public static /*final*/ int SDK_INT_FULL = 10_000_000;
  }

  public static class /*android.os.Build$*/ VersionBeforeBaklava {

    public static /*final*/ int SDK_INT = 35;
  }
}
