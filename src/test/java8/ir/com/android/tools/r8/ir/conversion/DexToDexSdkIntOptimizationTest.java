// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.conversion;

import static com.android.tools.r8.MarkerMatcher.assertMarkersMatch;
import static com.android.tools.r8.MarkerMatcher.markerBackend;
import static com.android.tools.r8.MarkerMatcher.markerCompilationMode;
import static com.android.tools.r8.MarkerMatcher.markerMinApi;
import static com.android.tools.r8.MarkerMatcher.markerTool;
import static com.android.tools.r8.utils.codeinspector.CodeMatchers.invokesMethod;
import static com.android.tools.r8.utils.codeinspector.Matchers.notIf;
import static org.hamcrest.CoreMatchers.allOf;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.D8TestBuilder;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.dex.Marker;
import com.android.tools.r8.dex.Marker.Tool;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.ExtractMarkerUtils;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.android.tools.r8.utils.internal.BooleanUtils;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class DexToDexSdkIntOptimizationTest extends TestBase {

  @Parameter(0)
  public boolean enableShareDebugInfoForDifferentParameterSizes;

  @Parameter(1)
  public boolean enableMappingOutput;

  @Parameter(2)
  public TestParameters parameters;

  @Parameters(name = "{2}, map output: {1}, share: {0}")
  public static List<Object[]> data() {
    return buildParameters(
        BooleanUtils.values(),
        BooleanUtils.values(),
        getTestParameters().withDefaultDexRuntime().build());
  }

  @Test
  public void test() throws Exception {
    runTest(Main.class, AndroidApiLevel.B, AndroidApiLevel.M, AndroidApiLevel.N);
  }

  @Test
  public void testSdkIntFull() throws Exception {
    runTest(
        MainSdkIntFull.class,
        AndroidApiLevel.BAKLAVA,
        AndroidApiLevel.BAKLAVA,
        AndroidApiLevel.BAKLAVA_1);
  }

  @Test
  public void testSdkIntFullNotOptimizedBelowBaklava() throws Exception {
    Path originalCompileResult =
        testForD8()
            .addProgramClassFileData(getMainClassFileData(MainSdkIntFull.class))
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().enableShareDebugInfoForDifferentParameterSizes =
                      enableShareDebugInfoForDifferentParameterSizes;
                  options.getTestingOptions().forcePcBasedEncoding = true;
                })
            .disableDesugaring()
            .internalEnableMappingOutput()
            .release()
            .setMinApi(AndroidApiLevel.V)
            .compile()
            .inspect(inspector -> inspect(inspector, MainSdkIntFull.class, true, false))
            .writeToZip();

    // Below BAKLAVA, canAssumeSdkIntFull() is false so DexToDexCodeOptimizations.shouldOptimize
    // skips methods reading only SDK_INT_FULL (preserving passthrough PC-based debug info).
    testForD8()
        .addProgramFiles(originalCompileResult)
        .addOptionsModification(
            options -> {
              assertFalse(options.enableDexToDexCodeOptimizations);
              options.enableDexToDexCodeOptimizations = true;
              options.getTestingOptions().enableShareDebugInfoForDifferentParameterSizes =
                  enableShareDebugInfoForDifferentParameterSizes;
            })
        .applyIf(enableMappingOutput, D8TestBuilder::internalEnableMappingOutput)
        .release()
        .setMinApi(AndroidApiLevel.V)
        .compile()
        .inspect(inspector -> inspect(inspector, MainSdkIntFull.class, true, false));
  }

  private void runTest(
      Class<?> mainClass,
      AndroidApiLevel initialApiLevel,
      AndroidApiLevel unoptimizedReoptApiLevel,
      AndroidApiLevel optimizedReoptApiLevel)
      throws Exception {
    Path originalCompileResult =
        testForD8()
            .addProgramClassFileData(getMainClassFileData(mainClass))
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().enableShareDebugInfoForDifferentParameterSizes =
                      enableShareDebugInfoForDifferentParameterSizes;
                  options.getTestingOptions().forcePcBasedEncoding = true;
                })
            .internalEnableMappingOutput()
            .release()
            .setMinApi(initialApiLevel)
            .compile()
            .inspect(inspector -> inspect(inspector, mainClass, true, false))
            .writeToZip();
    Collection<Marker> originalMarkers =
        ExtractMarkerUtils.extractMarkersFromFile(originalCompileResult);
    assertMarkersMatch(
        originalMarkers,
        allOf(
            markerTool(Tool.D8),
            markerCompilationMode(CompilationMode.RELEASE),
            markerBackend(Backend.DEX),
            markerMinApi(initialApiLevel)));

    // Compiling with D8 should normally not perform dex-to-dex optimizations.
    testForD8()
        .addProgramFiles(originalCompileResult)
        .addOptionsModification(
            options ->
                options.getTestingOptions().enableShareDebugInfoForDifferentParameterSizes =
                    enableShareDebugInfoForDifferentParameterSizes)
        .applyIf(enableMappingOutput, D8TestBuilder::internalEnableMappingOutput)
        .release()
        .setMinApi(optimizedReoptApiLevel)
        .compile()
        .inspect(inspector -> inspect(inspector, mainClass, true, false));

    // Dex-to-dex optimizations should not rewrite the code when no branches are simplified.
    testForD8()
        .addProgramFiles(originalCompileResult)
        .addOptionsModification(
            options -> {
              assertFalse(options.enableDexToDexCodeOptimizations);
              options.enableDexToDexCodeOptimizations = true;
              options.getTestingOptions().enableShareDebugInfoForDifferentParameterSizes =
                  enableShareDebugInfoForDifferentParameterSizes;
            })
        .applyIf(enableMappingOutput, D8TestBuilder::internalEnableMappingOutput)
        .release()
        .setMinApi(unoptimizedReoptApiLevel)
        .compile()
        .inspect(inspector -> inspect(inspector, mainClass, !enableMappingOutput, false));

    // Dex-to-dex optimizations should optimize the code.
    Path reoptimizedCompileResult =
        testForD8()
            .addProgramFiles(originalCompileResult)
            .addOptionsModification(
                options -> {
                  assertFalse(options.enableDexToDexCodeOptimizations);
                  options.enableDexToDexCodeOptimizations = true;
                  options.getTestingOptions().enableShareDebugInfoForDifferentParameterSizes =
                      enableShareDebugInfoForDifferentParameterSizes;
                })
            .applyIf(enableMappingOutput, D8TestBuilder::internalEnableMappingOutput)
            .release()
            .setMinApi(optimizedReoptApiLevel)
            .compile()
            .inspect(inspector -> inspect(inspector, mainClass, enableMappingOutput, true))
            .writeToZip();
    Collection<Marker> reoptimizedMarkers =
        ExtractMarkerUtils.extractMarkersFromFile(reoptimizedCompileResult);
    assertMarkersMatch(
        reoptimizedMarkers,
        allOf(
            markerTool(Tool.D8),
            markerCompilationMode(CompilationMode.RELEASE),
            markerBackend(Backend.DEX),
            markerMinApi(initialApiLevel)),
        allOf(
            markerTool(Tool.D8ReOpt),
            markerCompilationMode(CompilationMode.RELEASE),
            markerBackend(Backend.DEX),
            markerMinApi(optimizedReoptApiLevel)));
  }

  private void inspect(
      CodeInspector inspector, Class<?> mainClass, boolean expectPc, boolean expectOptimized) {
    ClassSubject mainClassSubject = inspector.clazz(mainClass);
    MethodSubject mainMethod = mainClassSubject.mainMethod();
    MethodSubject aboveMethod = mainClassSubject.uniqueMethodWithFinalName("above");
    MethodSubject belowMethod = mainClassSubject.uniqueMethodWithFinalName("below");
    assertThat(mainMethod, invokesMethod(aboveMethod));
    assertThat(mainMethod, notIf(invokesMethod(belowMethod), expectOptimized));
    assertEquals(
        expectPc, mainMethod.getMethod().getCode().asDexCode().getDebugInfo().isPcBasedInfo());
    assertTrue(aboveMethod.getMethod().getCode().asDexCode().getDebugInfo().isPcBasedInfo());
    assertTrue(belowMethod.getMethod().getCode().asDexCode().getDebugInfo().isPcBasedInfo());
  }

  private static byte[] getMainClassFileData(Class<?> mainClass) {
    return transformer(mainClass)
        .replaceClassDescriptorInMethodInstructions(
            descriptor(VERSION.class), "Landroid/os/Build$VERSION;")
        .transform();
  }

  static class Main {

    public static void main(String[] args) {
      if (VERSION.SDK_INT >= 24) {
        above();
      } else {
        below();
      }
    }

    private static void above() {
      System.out.println("Above");
    }

    private static void below() {
      System.out.println("Below");
    }
  }

  static class MainSdkIntFull {

    public static void main(String[] args) {
      if (VERSION.SDK_INT_FULL >= 3600_001) {
        above();
      } else {
        below();
      }
    }

    private static void above() {
      System.out.println("Above");
    }

    private static void below() {
      System.out.println("Below");
    }
  }

  public static class /*android.os.Build$*/ VERSION {

    public static /*final*/ int SDK_INT = -1;
    public static /*final*/ int SDK_INT_FULL = -1;
  }
}
