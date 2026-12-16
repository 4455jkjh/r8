// Copyright (c) 2019, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.shaking.assumevalues;

import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.OutputMode;
import com.android.tools.r8.R8FullTestBuilder;
import com.android.tools.r8.R8TestBuilder;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ThrowableConsumer;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.ToolHelper.DexVm.Version;
import com.android.tools.r8.jasmin.JasminBuilder;
import com.android.tools.r8.jasmin.JasminBuilder.ClassBuilder;
import com.android.tools.r8.shaking.ProguardAssumeNoSideEffectRule;
import com.android.tools.r8.shaking.ProguardConfigurationRule;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.internal.ThrowingConsumer;
import com.google.common.collect.ImmutableList;
import java.nio.file.Path;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class SynthesizedRulesFromApiLevelTest extends TestBase {

  private static final String mainClassName = "MainClass";
  private static final String compatLibraryClassName = "CompatLibrary";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withDefaultRuntimes().build();
  }

  // Simple mock implementation of class android.os.Build$VERSION with just the SDK_INT field.
  private Path mockAndroidRuntimeLibrary(AndroidApiLevel apiLevel) throws Exception {
    JasminBuilder builder = new JasminBuilder();
    ClassBuilder classBuilder;

    classBuilder = builder.addClass("android.os.Build$VERSION");
    classBuilder.addStaticFinalField("SDK_INT", "I", Integer.toString(apiLevel.getMajor()));

    classBuilder = builder.addClass("android.os.Native");
    classBuilder.addStaticMethod(
        "method",
        ImmutableList.of(),
        "V",
        "  getstatic java/lang/System/out Ljava/io/PrintStream;",
        "  ldc \" Native\"",
        "  invokevirtual java/io/PrintStream/print(Ljava.lang.String;)V",
        "  return");

    return writeToJar(builder);
  }

  private Path buildMockAndroidRuntimeLibrary(Path mockAndroidRuntimeLibrary) throws Exception {
    // Build the mock library containing android.os.Build.VERSION with D8.
    Path library = temp.newFolder().toPath().resolve("library.jar");
    D8.run(
        D8Command.builder()
            .addProgramFiles(mockAndroidRuntimeLibrary)
            .setOutput(library, OutputMode.DexIndexed)
            .build());
    return library;
  }

  private Path buildApp(AndroidApiLevel apiLevelForNative) throws Exception {
    JasminBuilder builder = new JasminBuilder();
    ClassBuilder classBuilder;

    classBuilder = builder.addClass(compatLibraryClassName);

    classBuilder.addStaticMethod(
        "compatMethod",
        ImmutableList.of(),
        "V",
        ".limit stack 2",
        "  getstatic java/lang/System/out Ljava/io/PrintStream;",
        "  ldc \" Compat\"",
        "  invokevirtual java/io/PrintStream/print(Ljava.lang.String;)V",
        "  return");

    classBuilder.addStaticMethod(
        "method",
        ImmutableList.of(),
        "V",
        ".limit stack 2",
        "  getstatic android/os/Build$VERSION/SDK_INT I",
        "  ldc " + apiLevelForNative.getMajor(),
        "if_icmpge Native",
        "  invokestatic " + compatLibraryClassName + "/compatMethod()V",
        "  return",
        "Native:",
        "  invokestatic android.os.Native/method()V",
        "  return");

    classBuilder = builder.addClass(mainClassName);

    classBuilder.addStaticMethod(
        "getSdkInt",
        ImmutableList.of(),
        "I",
        ".limit stack 1",
        "getstatic android/os/Build$VERSION/SDK_INT I",
        "ireturn");

    classBuilder.addMainMethod(
        ".limit stack 2",
        ".limit locals 1",
        "getstatic java/lang/System/out Ljava/io/PrintStream;",
        "invokestatic " + mainClassName + "/getSdkInt()I",
        "invokevirtual java/io/PrintStream/print(I)V",
        "invokestatic " + compatLibraryClassName + "/method()V",
        "return");

    return writeToJar(builder);
  }

  private enum SynthesizedRule {
    PRESENT,
    NOT_PRESENT
  }

  private void checkSynthesizedRuleExpectation(
      List<ProguardConfigurationRule> synthesizedRules, SynthesizedRule expected) {
    assertEquals(
        expected == SynthesizedRule.PRESENT, findSynthesizedApiLevelRule(synthesizedRules) != null);
  }

  private void noSynthesizedRules(List<ProguardConfigurationRule> synthesizedRules) {
    assertTrue(synthesizedRules.isEmpty());
  }

  private void runTest(
      AndroidApiLevel buildApiLevel,
      AndroidApiLevel runtimeApiLevel,
      AndroidApiLevel nativeApiLevel,
      String expectedOutput,
      ThrowableConsumer<R8FullTestBuilder> configuration,
      ThrowingConsumer<CodeInspector, RuntimeException> inspector,
      List<String> additionalKeepRules,
      SynthesizedRule synthesizedRule)
      throws Exception {
    assertTrue(runtimeApiLevel.getMajor() >= buildApiLevel.getMajor());
    if (parameters.isDexRuntime()) {
      Path androidRuntimeLibraryMock = mockAndroidRuntimeLibrary(runtimeApiLevel);
      testForR8(parameters.getBackend())
          .setMinApi(buildApiLevel)
          .addProgramFiles(buildApp(nativeApiLevel))
          .addClasspathFiles(androidRuntimeLibraryMock)
          .enableProguardTestOptions()
          .addKeepRules("-neverinline class " + compatLibraryClassName + " { *; }")
          .addKeepMainRule(mainClassName)
          .addKeepRules(additionalKeepRules)
          .apply(configuration)
          .compile()
          .inspectSyntheticProguardRules(
              syntheticProguardRules ->
                  checkSynthesizedRuleExpectation(syntheticProguardRules, synthesizedRule))
          .inspect(inspector)
          .addRunClasspathFiles(buildMockAndroidRuntimeLibrary(androidRuntimeLibraryMock))
          .run(parameters.getRuntime(), mainClassName)
          .assertSuccessWithOutput(expectedOutput);
    } else {
      Path androidRuntimeLibraryMock = mockAndroidRuntimeLibrary(AndroidApiLevel.D);
      testForR8(parameters.getBackend())
          .addProgramFiles(buildApp(nativeApiLevel))
          .addKeepMainRule(mainClassName)
          .addKeepRules(additionalKeepRules)
          .addDontWarn("android.os.Build$VERSION", "android.os.Native")
          .apply(configuration)
          .compile()
          .inspectSyntheticProguardRules(this::noSynthesizedRules)
          .addRunClasspathFiles(androidRuntimeLibraryMock)
          .run(parameters.getRuntime(), mainClassName)
          .assertSuccessWithOutput(expectedResultForCompat(AndroidApiLevel.D));
    }
  }

  private void runTest(
      AndroidApiLevel buildApiLevel,
      AndroidApiLevel runtimeApiLevel,
      AndroidApiLevel nativeApiLevel,
      String expectedOutput,
      ThrowingConsumer<CodeInspector, RuntimeException> inspector)
      throws Exception {
    runTest(
        buildApiLevel,
        runtimeApiLevel,
        nativeApiLevel,
        expectedOutput,
        null,
        inspector,
        ImmutableList.of(),
        SynthesizedRule.PRESENT);
  }

  private String expectedResultForNative(AndroidApiLevel runtimeApiLevel) {
    return runtimeApiLevel.getMajor() + " Native";
  }

  private String expectedResultForCompat(AndroidApiLevel runtimeApiLevel) {
    return runtimeApiLevel.getMajor() + " Compat";
  }

  private void compatCodePresent(CodeInspector inspector) {
    ClassSubject compatLibrary = inspector.clazz(compatLibraryClassName);
    assertThat(compatLibrary, isPresent());
    assertThat(compatLibrary.uniqueMethodWithOriginalName("compatMethod"), isPresent());
  }

  private void compatCodeNotPresent(CodeInspector inspector) {
    ClassSubject compatLibrary = inspector.clazz(compatLibraryClassName);
    assertThat(compatLibrary, isPresent());
    assertThat(compatLibrary.uniqueMethodWithOriginalName("compatMethod"), not(isPresent()));
  }

  @Test
  public void testNoExplicitAssumeValuesRuleNative() throws Exception {
    assumeTrue(
        parameters.isCfRuntime() || parameters.getDexRuntimeVersion().isNewerThan(Version.V7_0_0));
    runTest(
        AndroidApiLevel.O_MR1,
        AndroidApiLevel.O_MR1,
        AndroidApiLevel.O_MR1,
        expectedResultForNative(AndroidApiLevel.O_MR1),
        this::compatCodeNotPresent);
  }

  @Test
  public void testNoExplicitAssumeValuesRuleCompatPresent() throws Exception {
    assumeTrue(
        parameters.isCfRuntime() || parameters.getDexRuntimeVersion().isNewerThan(Version.V7_0_0));
    runTest(
        AndroidApiLevel.O,
        AndroidApiLevel.O_MR1,
        AndroidApiLevel.O_MR1,
        expectedResultForNative(AndroidApiLevel.O_MR1),
        this::compatCodePresent);
  }

  @Test
  public void testNoExplicitAssumeValuesRuleCompatUsed() throws Exception {
    assumeTrue(
        parameters.isCfRuntime() || parameters.getDexRuntimeVersion().isNewerThan(Version.V7_0_0));
    runTest(
        AndroidApiLevel.O,
        AndroidApiLevel.O,
        AndroidApiLevel.O_MR1,
        expectedResultForCompat(AndroidApiLevel.O),
        this::compatCodePresent);
  }

  @Test
  public void testExplicitAssumeValuesRuleWhichMatchAndDontKeepCompat() throws Exception {
    assumeTrue(
        parameters.isCfRuntime() || parameters.getDexRuntimeVersion().isNewerThan(Version.V7_0_0));
    runTest(
        AndroidApiLevel.O_MR1,
        AndroidApiLevel.O_MR1,
        AndroidApiLevel.O_MR1,
        expectedResultForNative(AndroidApiLevel.O_MR1),
        builder -> {
          // android.os.Build$VERSION only exists in the Android runtime.
          builder.allowUnusedProguardConfigurationRules(parameters.isCfRuntime());
        },
        this::compatCodeNotPresent,
        ImmutableList.of(
            "-assumevalues class android.os.Build$VERSION { public static final int SDK_INT return "
                + AndroidApiLevel.O_MR1.getMajor()
                + "..1000; }"),
        SynthesizedRule.NOT_PRESENT);
  }

  @Test
  public void testExplicitAssumeValuesRulesWhichMatchAndKeepCompat() throws Exception {
    assumeTrue(
        parameters.isCfRuntime() || parameters.getDexRuntimeVersion().isNewerThan(Version.V7_0_0));
    String[] rules =
        new String[] {
          "-assumevalues class android.os.Build$VERSION { int SDK_INT return 1..1000; }",
          "-assumevalues class android.os.Build$VERSION { % SDK_INT return 1..1000; }",
          "-assumevalues class android.os.Build$VERSION { int * return 1..1000; }",
          "-assumevalues class android.os.Build$VERSION extends java.lang.Object { int SDK_INT"
              + " return 1..1000; }",
          "-assumevalues !interface android.os.Build$VERSION { int SDK_INT return 1..1000; }",
          "-assumevalues public !final class android.os.Build$VERSION { int SDK_INT return"
              + " 1..1000; }",
          "-assumevalues class android.os.Build$VERSION { public protected int SDK_INT return"
              + " 1..1000; }",
          "-assumevalues class android.os.Build$VERSION { <fields>; }",
          "-assumevalues class android.os.Build$VERSION { *; }"
        };

    for (String rule : rules) {
      runTest(
          AndroidApiLevel.O_MR1,
          AndroidApiLevel.O_MR1,
          AndroidApiLevel.O_MR1,
          expectedResultForNative(AndroidApiLevel.O_MR1),
          builder ->
              builder.allowUnusedProguardConfigurationRules(
                  parameters.isCfRuntime() || !rule.contains("return")),
          this::compatCodePresent,
          ImmutableList.of(rule),
          SynthesizedRule.NOT_PRESENT);
    }
  }

  @Test
  public void testExplicitAssumeValuesRulesWhichDoesNotMatch() throws Exception {
    assumeTrue(
        parameters.isCfRuntime() || parameters.getDexRuntimeVersion().isNewerThan(Version.V7_0_0));
    String[] rules =
        new String[] {
          "-assumevalues class * { !public int SDK_INT return 1..1000; }",
          "-assumevalues class * { !static int SDK_INT return 1..1000; }",
          "-assumevalues class * { !final int SDK_INT return 1..1000; }",
          "-assumevalues class * { protected int SDK_INT return 1..1000; }",
          "-assumevalues class * { private int SDK_INT return 1..1000; }",
          "-assumevalues class android.os.Build$VERSION { private <fields>; }",
          "-assumevalues class android.os.Build$VERSION { @com.example.SideEffectFree <fields>; }",
          "-assumevalues class android.os.Build$VERSION { @com.example.SideEffectFree *; }",
          "-assumevalues class android.os.Build$VERSION { synthetic int SDK_INT return 1..1000; }",
          "-assumevalues class android.os.Build$VERSION { !static int SDK_INT return 1..1000; }",
          "-assumevalues !class android.os.Build$VERSION { int SDK_INT return 1..1000; }",
          "-assumevalues final class android.os.Build$VERSION { int SDK_INT return 1..1000; }",
          "-assumevalues !public class android.os.Build$VERSION { int SDK_INT return 1..1000; }"
        };
    for (String rule : rules) {
      runTest(
          AndroidApiLevel.O_MR1,
          AndroidApiLevel.O_MR1,
          AndroidApiLevel.O_MR1,
          expectedResultForNative(AndroidApiLevel.O_MR1),
          R8TestBuilder::allowUnusedProguardConfigurationRules,
          this::compatCodeNotPresent,
          ImmutableList.of(rule),
          SynthesizedRule.PRESENT);
    }
  }

  @Test
  public void testUnknownApiLevelRule() throws Exception {
    parameters.assumeDexRuntime();
    List<ProguardConfigurationRule> rules =
        testForR8(parameters.getBackend())
            .addProgramClasses(TestClass.class)
            .addKeepMainRule(TestClass.class)
            .setMinApi(AndroidApiLevel.ANDROID_PLATFORM_CONSTANT)
            .compile()
            .getSyntheticProguardRules();
    ProguardConfigurationRule rule = findSynthesizedApiLevelRule(rules);
    assertNotNull("Expected to find rule for SDK_INT value range", rule);
    String ruleText = rule.toString();
    assertThat(
        ruleText,
        containsString(
            "SDK_INT return " + AndroidApiLevel.UNKNOWN.getMajor() + ".." + Integer.MAX_VALUE));
    assertThat(ruleText, not(containsString("SDK_INT_FULL")));
  }

  private ProguardConfigurationRule findSynthesizedApiLevelRule(
      List<ProguardConfigurationRule> synthesizedRules) {
    for (ProguardConfigurationRule rule : synthesizedRules) {
      if (rule instanceof ProguardAssumeNoSideEffectRule
          && rule.getOrigin().part().contains("SYNTHESIZED_FROM_API_LEVEL")) {
        return rule;
      }
    }
    return null;
  }

  private ProguardConfigurationRule getSynthesizedApiLevelRule(
      AndroidApiLevel minApi, String... keepRules) throws Exception {
    return findSynthesizedApiLevelRule(
        testForR8(parameters.getBackend())
            .addProgramClasses(TestClass.class)
            .addLibraryFiles(ToolHelper.getLatestAndroidJar())
            .addKeepRules(keepRules)
            .addKeepMainRule(TestClass.class)
            .setMinApi(minApi)
            .compile()
            .getSyntheticProguardRules());
  }

  @Test
  public void testSdkIntFullSynthesizedRules() throws Exception {
    parameters.assumeDexRuntime();
    // Below BAKLAVA, only SDK_INT is synthesized (SDK_INT_FULL is backported).
    ProguardConfigurationRule ruleV = getSynthesizedApiLevelRule(AndroidApiLevel.V);
    assertNotNull(ruleV);
    assertEquals("<SYNTHESIZED_FROM_API_LEVEL_35>", ruleV.getOrigin().part());
    assertThat(ruleV.toString(), containsString("SDK_INT return 35.." + Integer.MAX_VALUE));
    assertThat(ruleV.toString(), not(containsString("SDK_INT_FULL")));

    // At BAKLAVA (36.0), both SDK_INT and SDK_INT_FULL are synthesized.
    ProguardConfigurationRule ruleBaklava = getSynthesizedApiLevelRule(AndroidApiLevel.BAKLAVA);
    assertNotNull(ruleBaklava);
    assertEquals("<SYNTHESIZED_FROM_API_LEVEL_36>", ruleBaklava.getOrigin().part());
    assertThat(ruleBaklava.toString(), containsString("SDK_INT return 36.." + Integer.MAX_VALUE));
    assertThat(
        ruleBaklava.toString(),
        containsString("SDK_INT_FULL return 3600000.." + Integer.MAX_VALUE));

    // At BAKLAVA_1 (36.1), SDK_INT uses major (36) while SDK_INT_FULL uses encoded 36.1 (3600001).
    ProguardConfigurationRule ruleBaklava1 = getSynthesizedApiLevelRule(AndroidApiLevel.BAKLAVA_1);
    assertNotNull(ruleBaklava1);
    assertEquals("<SYNTHESIZED_FROM_API_LEVEL_36.1>", ruleBaklava1.getOrigin().part());
    assertThat(ruleBaklava1.toString(), containsString("SDK_INT return 36.." + Integer.MAX_VALUE));
    assertThat(
        ruleBaklava1.toString(),
        containsString("SDK_INT_FULL return 3600001.." + Integer.MAX_VALUE));
  }

  @Test
  public void testExplicitAssumeValuesRulesForSdkIntAndSdkIntFull() throws Exception {
    parameters.assumeDexRuntime();
    // Explicit SDK_INT rule suppresses only SDK_INT; SDK_INT_FULL is still synthesized.
    ProguardConfigurationRule ruleExplicitSdkInt =
        getSynthesizedApiLevelRule(
            AndroidApiLevel.BAKLAVA_1,
            "-assumevalues class android.os.Build$VERSION { public static final int SDK_INT"
                + " return 1..1000; }");
    assertNotNull(ruleExplicitSdkInt);
    assertThat(ruleExplicitSdkInt.toString(), not(containsString("SDK_INT return")));
    assertThat(
        ruleExplicitSdkInt.toString(),
        containsString("SDK_INT_FULL return 3600001.." + Integer.MAX_VALUE));

    // Explicit SDK_INT_FULL rule suppresses only SDK_INT_FULL; SDK_INT is still synthesized.
    ProguardConfigurationRule ruleExplicitSdkIntFull =
        getSynthesizedApiLevelRule(
            AndroidApiLevel.BAKLAVA_1,
            "-assumevalues class android.os.Build$VERSION { public static final int"
                + " SDK_INT_FULL return 1..10000000; }");
    assertNotNull(ruleExplicitSdkIntFull);
    assertThat(
        ruleExplicitSdkIntFull.toString(),
        containsString("SDK_INT return 36.." + Integer.MAX_VALUE));
    assertThat(ruleExplicitSdkIntFull.toString(), not(containsString("SDK_INT_FULL")));

    // Wildcard rule matching both fields suppresses the entire synthesized rule.
    assertNull(
        getSynthesizedApiLevelRule(
            AndroidApiLevel.BAKLAVA_1,
            "-assumevalues class android.os.Build$VERSION { int * return 1..10000000; }"));
  }

  static class TestClass {

    public static void main(String[] args) {
      System.out.println("Hello!");
    }
  }
}
