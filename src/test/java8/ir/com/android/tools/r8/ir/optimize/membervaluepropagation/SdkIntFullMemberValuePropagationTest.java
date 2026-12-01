// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.optimize.membervaluepropagation;

import static com.android.tools.r8.utils.codeinspector.CodeMatchers.accessesField;
import static com.android.tools.r8.utils.codeinspector.CodeMatchers.containsConstString;
import static com.android.tools.r8.utils.codeinspector.CodeMatchers.invokesMethod;
import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static com.android.tools.r8.utils.codeinspector.Matchers.notIf;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.graph.AccessFlags;
import com.android.tools.r8.references.FieldReference;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.codeinspector.InstructionSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.android.tools.r8.utils.internal.StringUtils;
import com.google.common.collect.ImmutableList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;

@RunWith(Parameterized.class)
public class SdkIntFullMemberValuePropagationTest extends TestBase {

  private enum Compiler {
    D8,
    R8
  }

  public enum Rule {
    EMPTY("", false, false, false),
    ASSUME_NO_SIDE_EFFECTS_36_1(
        StringUtils.lines(
            "-assumenosideeffects class android.os.Build$VERSION {",
            "  public static int SDK_INT_FULL return 3600001;",
            "}"),
        true,
        true,
        true),
    ASSUME_NO_SIDE_EFFECTS_36_1_RANGE(
        StringUtils.lines(
            "-assumenosideeffects class android.os.Build$VERSION {",
            "  public static int SDK_INT_FULL return 3600001..3600002;",
            "}"),
        true,
        true,
        true),
    ASSUME_VALUES_36_1(
        StringUtils.lines(
            "-assumevalues class android.os.Build$VERSION {",
            "  public static int SDK_INT_FULL return 3600001;",
            "}"),
        true,
        false,
        true),
    ASSUME_VALUES_36_1_RANGE(
        StringUtils.lines(
            "-assumevalues class android.os.Build$VERSION {",
            "  public static int SDK_INT_FULL return 3600001..3700000;",
            "}"),
        true,
        false,
        true),
    ASSUME_VALUES_WIDE_RANGE(
        StringUtils.lines(
            "-assumevalues class android.os.Build$VERSION {",
            "  public static int SDK_INT_FULL return 1..10000000;",
            "}"),
        true,
        false,
        false),
    ASSUME_VALUES_SDK_INT_ONLY(
        StringUtils.lines(
            "-assumevalues class android.os.Build$VERSION {",
            "  public static final int SDK_INT return 1..1000;",
            "}"),
        false,
        false,
        false);

    private final String rule;
    private final boolean overridesSdkIntFull;
    private final boolean isSideEffectFree;
    private final boolean assumesAtLeast36_1;

    Rule(
        String rule,
        boolean overridesSdkIntFull,
        boolean isSideEffectFree,
        boolean assumesAtLeast36_1) {
      this.rule = rule;
      this.overridesSdkIntFull = overridesSdkIntFull;
      this.isSideEffectFree = isSideEffectFree;
      this.assumesAtLeast36_1 = assumesAtLeast36_1;
    }

    String getRule() {
      return rule;
    }

    boolean overridesSdkIntFull() {
      return overridesSdkIntFull;
    }

    boolean isSideEffectFree() {
      return isSideEffectFree;
    }

    boolean assumesAtLeast36_1() {
      return assumesAtLeast36_1;
    }
  }

  @Parameter(0)
  public TestParameters parameters;

  @Parameter(1)
  public Rule rule;

  @Parameterized.Parameters(name = "{0}, rule: {1}")
  public static List<Object[]> data() {
    return buildParameters(
        getTestParameters()
            .withDexRuntimesAndAllApiLevels()
            .withApiLevel(AndroidApiLevel.V)
            .withApiLevel(AndroidApiLevel.BAKLAVA)
            .withApiLevel(AndroidApiLevel.BAKLAVA_1)
            .build(),
        Rule.values());
  }

  @Test
  public void testD8() throws Exception {
    assumeTrue(rule == Rule.EMPTY);
    testForD8(parameters)
        .addProgramClassFileData(getTransformedMainClass())
        .addProgramClasses(CompatBranch.class)
        .addLibraryFiles(parameters.getDefaultAndroidJarAbove(AndroidApiLevel.BAKLAVA))
        .release()
        .compile()
        .inspect(inspector -> verifyOutput(inspector, Compiler.D8))
        .addRunClasspathClassFileData(getTransformedBuildVersionClass())
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines(getExpectedOutput(Compiler.D8));
  }

  @Test
  public void testR8() throws Exception {
    testForR8(parameters)
        .addProgramClassFileData(getTransformedMainClass())
        .addProgramClasses(CompatBranch.class)
        .addKeepMainRule(Main.class)
        .addKeepRules(rule.getRule())
        .enableInliningAnnotations()
        .addLibraryFiles(parameters.getDefaultAndroidJarAbove(AndroidApiLevel.BAKLAVA))
        .compile()
        .inspect(inspector -> verifyOutput(inspector, Compiler.R8))
        .addRunClasspathClassFileData(getTransformedBuildVersionClass())
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines(getExpectedOutput(Compiler.R8));
  }

  private boolean isSdkIntFullModeled() {
    return parameters.getApiLevel().isGreaterThanOrEqualTo(AndroidApiLevel.BAKLAVA)
        && parameters.getApiLevel().isLessThanOrEqualTo(AndroidApiLevel.LATEST);
  }

  private boolean expectBelow36Eliminated(Compiler compiler) {
    if (!isSdkIntFullModeled()) {
      return false;
    }
    if (compiler == Compiler.R8 && rule.overridesSdkIntFull()) {
      return rule.assumesAtLeast36_1();
    }
    return true;
  }

  private boolean expectBranchEliminated(Compiler compiler) {
    if (!isSdkIntFullModeled()) {
      return false;
    }
    if (compiler == Compiler.R8 && rule.overridesSdkIntFull()) {
      return rule.assumesAtLeast36_1();
    }
    return parameters.getApiLevel().isGreaterThanOrEqualTo(AndroidApiLevel.BAKLAVA_1);
  }

  private List<String> getExpectedOutput(Compiler compiler) {
    if (expectBranchEliminated(compiler)) {
      return ImmutableList.of(">=36.1");
    }
    if (expectBelow36Eliminated(compiler)) {
      return ImmutableList.of("36.0", "compat");
    }
    return ImmutableList.of("<36.0");
  }

  private static byte[] getTransformedMainClass() {
    return transformer(Main.class)
        .replaceClassDescriptorInMethodInstructions(
            descriptor(VERSION.class), "Landroid/os/Build$VERSION;")
        .transform();
  }

  private static byte[] getTransformedBuildVersionClass() throws NoSuchFieldException {
    return transformer(VERSION.class)
        .setClassDescriptor("Landroid/os/Build$VERSION;")
        .setAccessFlags(VERSION.class.getDeclaredField("SDK_INT"), AccessFlags::setFinal)
        .setAccessFlags(VERSION.class.getDeclaredField("SDK_INT_FULL"), AccessFlags::setFinal)
        .transform();
  }

  private void verifyOutput(CodeInspector inspector, Compiler compiler) {
    ClassSubject classSubject = inspector.clazz(Main.class);
    assertThat(classSubject, isPresent());

    MethodSubject mainSubject = classSubject.mainMethod();
    assertThat(mainSubject, isPresent());

    FieldReference sdkIntFullField =
        inspector.getFactory().androidOsBuildVersionMembers.SDK_INT_FULL.asFieldReference();
    boolean modeled = isSdkIntFullModeled();
    boolean expectBelow36Eliminated = expectBelow36Eliminated(compiler);
    boolean expectBranchEliminated = expectBranchEliminated(compiler);

    // For minApi >= BAKLAVA (36.0), SDK_INT_FULL is assumed >= 3600000 unless overridden by a
    // wider explicit rule, so <36.0 is dead. Below BAKLAVA, SDK_INT_FULL is backported in CF-to-CF.
    assertThat(mainSubject, notIf(containsConstString("<36.0"), expectBelow36Eliminated));
    assertThat(mainSubject, containsConstString(">=36.1"));
    assertThat(mainSubject, notIf(containsConstString("36.0"), expectBranchEliminated));

    boolean hasIf = mainSubject.streamInstructions().anyMatch(InstructionSubject::isIf);
    assertEquals(!expectBranchEliminated, hasIf);

    boolean expectReadsSdkIntFull;
    if (!modeled) {
      // Backported to a helper method; Main.main does not directly read SDK_INT_FULL.
      expectReadsSdkIntFull = false;
    } else if (compiler == Compiler.D8 || !rule.overridesSdkIntFull()) {
      expectReadsSdkIntFull = !expectBranchEliminated;
    } else {
      expectReadsSdkIntFull = !rule.isSideEffectFree();
    }
    assertThat(mainSubject, notIf(accessesField(sdkIntFullField), !expectReadsSdkIntFull));

    if (compiler == Compiler.R8) {
      ClassSubject compatBranch = inspector.clazz(CompatBranch.class);
      if (expectBranchEliminated) {
        assertThat(compatBranch, isAbsent());
      } else {
        assertThat(compatBranch, isPresent());
        MethodSubject compatMethod = compatBranch.uniqueMethodWithOriginalName("compat");
        assertThat(compatMethod, isPresent());
        assertThat(mainSubject, invokesMethod(compatMethod));
      }
    }
  }

  static class CompatBranch {

    @NeverInline
    static void compat() {
      System.out.println("compat");
    }
  }

  static class Main {

    public static void main(String[] args) {
      if (VERSION.SDK_INT_FULL >= 3600_001) {
        System.out.println(">=36.1");
      } else if (VERSION.SDK_INT_FULL >= 3600_000) {
        System.out.println("36.0");
        CompatBranch.compat();
      } else {
        System.out.println("<36.0");
      }
    }
  }

  public static class /*android.os.Build$*/ VERSION {

    public static /*final*/ int SDK_INT = -1;
    public static /*final*/ int SDK_INT_FULL = -1;
  }
}
