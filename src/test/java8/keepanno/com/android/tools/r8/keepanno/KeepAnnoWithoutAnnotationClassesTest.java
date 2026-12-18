// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;

import androidx.annotation.keep.UsesReflectionToConstruct;
import com.android.tools.r8.DiagnosticsHandler;
import com.android.tools.r8.ExtractKeepAnnoRules;
import com.android.tools.r8.ExtractKeepAnnoRulesCommand;
import com.android.tools.r8.StringConsumer;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.keepanno.annotations.KeepTarget;
import com.android.tools.r8.keepanno.annotations.UsesReflection;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.android.tools.r8.utils.internal.StringUtils;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

/**
 * Tests keep-annotation handling without annotation class files for entry points and behaviors not
 * covered by {@link KeepAnnoTestBuilder}: {@link ExtractKeepAnnoRules#run} (including per-package
 * {@code -dontwarn} deduplication across multiple classes for both AndroidX and legacy packages),
 * R8 stripping under {@code -keepattributes RuntimeInvisibleAnnotations} while retaining other
 * {@code CLASS}-retained annotations, {@code
 * R8Command.Builder#setEnableExperimentalKeepAnnotations(true)}, and D8 CF pass-through preserving
 * keep annotations.
 */
@RunWith(Parameterized.class)
public class KeepAnnoWithoutAnnotationClassesTest extends TestBase {

  static final String EXPECTED = StringUtils.lines("KeptTarget", "KeptTarget2");

  @Parameter public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withDefaultRuntimes().withMaximumApiLevel().build();
  }

  private String extractRules(Class<?>... classes) throws Exception {
    StringBuilder rules = new StringBuilder();
    ExtractKeepAnnoRulesCommand.Builder builder =
        ExtractKeepAnnoRulesCommand.builder()
            .setRulesConsumer(
                new StringConsumer() {
                  @Override
                  public void accept(String string, DiagnosticsHandler handler) {
                    rules.append(string);
                  }
                });
    for (Class<?> clazz : classes) {
      builder.addProgramFiles(ToolHelper.getClassFileForTestClass(clazz));
    }
    ExtractKeepAnnoRules.run(builder.build());
    return rules.toString();
  }

  @Test
  public void testExtractKeepAnnoRulesAndroidX() throws Exception {
    String rules =
        extractRules(AndroidXMain.class, AndroidXHelper.class, KeptTarget.class, KeptTarget2.class);
    List<String> dontWarnLines =
        Arrays.stream(rules.split("\n"))
            .filter(line -> line.startsWith("-dontwarn "))
            .collect(Collectors.toList());
    assertEquals(1, dontWarnLines.size());
    assertEquals("-dontwarn androidx.annotation.keep.**", dontWarnLines.get(0));

    testForR8(parameters.getBackend())
        .addProgramClasses(
            AndroidXMain.class, AndroidXHelper.class, KeptTarget.class, KeptTarget2.class)
        .addKeepMainRule(AndroidXMain.class)
        .addKeepRules(rules)
        .allowUnusedDontWarnKeepAnnotations()
        .setMinApi(parameters)
        .run(parameters.getRuntime(), AndroidXMain.class)
        .assertSuccessWithOutput(EXPECTED);
  }

  @Test
  public void testExtractKeepAnnoRulesLegacy() throws Exception {
    String rules =
        extractRules(LegacyMain.class, LegacyHelper.class, KeptTarget.class, KeptTarget2.class);
    List<String> dontWarnLines =
        Arrays.stream(rules.split("\n"))
            .filter(line -> line.startsWith("-dontwarn "))
            .collect(Collectors.toList());
    assertEquals(1, dontWarnLines.size());
    assertEquals("-dontwarn com.android.tools.r8.keepanno.annotations.**", dontWarnLines.get(0));

    testForR8(parameters.getBackend())
        .addProgramClasses(
            LegacyMain.class, LegacyHelper.class, KeptTarget.class, KeptTarget2.class)
        .addKeepMainRule(LegacyMain.class)
        .addKeepRules(rules)
        .allowUnusedDontWarnKeepAnnotations()
        .setMinApi(parameters)
        .run(parameters.getRuntime(), LegacyMain.class)
        .assertSuccessWithOutput(EXPECTED);
  }

  @Test
  public void testR8StripsKeepAnnotationsWithKeepInvisibleAnnotations() throws Exception {
    testForR8(parameters.getBackend())
        .addProgramClasses(AndroidXWithOtherAnnoMain.class, KeptTarget.class, OtherClassAnno.class)
        .addKeepMainRule(AndroidXWithOtherAnnoMain.class)
        .addKeepClassRules(OtherClassAnno.class)
        .addKeepRules("-keep class " + KeptTarget.class.getTypeName() + " { <init>(); }")
        .addKeepRules("-keepattributes RuntimeInvisibleAnnotations")
        .setMinApi(parameters)
        .compile()
        .inspect(
            inspector -> {
              ClassSubject mainSubject = inspector.clazz(AndroidXWithOtherAnnoMain.class);
              assertThat(mainSubject, isPresent());
              assertThat(mainSubject.annotation(OtherClassAnno.class), isPresent());
              MethodSubject mainMethod = mainSubject.mainMethod();
              assertThat(mainMethod, isPresent());
              assertThat(mainMethod.annotation(UsesReflectionToConstruct.class), isAbsent());
              assertThat(mainMethod.annotation(OtherClassAnno.class), isPresent());
            })
        .run(parameters.getRuntime(), AndroidXWithOtherAnnoMain.class)
        .assertSuccessWithOutput(StringUtils.lines("KeptTarget"));
  }

  @Test
  public void testR8CommandEnableExperimentalKeepAnnotations() throws Exception {
    testForR8(parameters.getBackend())
        .addProgramClasses(
            AndroidXMain.class, AndroidXHelper.class, KeptTarget.class, KeptTarget2.class)
        .addKeepMainRule(AndroidXMain.class)
        .apply(b -> b.getBuilder().setEnableExperimentalKeepAnnotations(true))
        .allowUnusedDontWarnKeepAnnotations()
        .setMinApi(parameters)
        .run(parameters.getRuntime(), AndroidXMain.class)
        .assertSuccessWithOutput(EXPECTED);
  }

  @Test
  public void testD8CfPreservesKeepAnnotations() throws Exception {
    parameters.assumeCfRuntime();
    testForD8(parameters.getBackend())
        .addProgramClasses(
            AndroidXMain.class, AndroidXHelper.class, KeptTarget.class, KeptTarget2.class)
        .setIntermediate(true)
        .compile()
        .inspect(
            inspector -> {
              MethodSubject mainMethod = inspector.clazz(AndroidXMain.class).mainMethod();
              assertThat(mainMethod, isPresent());
              assertThat(mainMethod.annotation(UsesReflectionToConstruct.class), isPresent());
            })
        .run(parameters.getRuntime(), AndroidXMain.class)
        .assertSuccessWithOutput(EXPECTED);
  }

  @Retention(RetentionPolicy.CLASS)
  @interface OtherClassAnno {}

  static class KeptTarget {
    public KeptTarget() {}

    @Override
    public String toString() {
      return "KeptTarget";
    }
  }

  static class KeptTarget2 {
    public KeptTarget2() {}

    @Override
    public String toString() {
      return "KeptTarget2";
    }
  }

  static class AndroidXMain {
    @UsesReflectionToConstruct(
        classConstant = KeptTarget.class,
        parameterTypes = {})
    public static void main(String[] args) throws Exception {
      System.out.println(
          Class.forName(KeptTarget.class.getName()).getDeclaredConstructor().newInstance());
      AndroidXHelper.createTarget2();
    }
  }

  @OtherClassAnno
  static class AndroidXWithOtherAnnoMain {
    @OtherClassAnno
    @UsesReflectionToConstruct(
        classConstant = KeptTarget.class,
        parameterTypes = {})
    public static void main(String[] args) throws Exception {
      System.out.println(
          Class.forName(KeptTarget.class.getName()).getDeclaredConstructor().newInstance());
    }
  }

  static class AndroidXHelper {
    @UsesReflectionToConstruct(
        classConstant = KeptTarget2.class,
        parameterTypes = {})
    public static void createTarget2() throws Exception {
      System.out.println(
          Class.forName(KeptTarget2.class.getName()).getDeclaredConstructor().newInstance());
    }
  }

  static class LegacyMain {
    @UsesReflection(@KeepTarget(classConstant = KeptTarget.class, methodName = "<init>"))
    public static void main(String[] args) throws Exception {
      System.out.println(
          Class.forName(KeptTarget.class.getName()).getDeclaredConstructor().newInstance());
      LegacyHelper.createTarget2();
    }
  }

  static class LegacyHelper {
    @UsesReflection(@KeepTarget(classConstant = KeptTarget2.class, methodName = "<init>"))
    public static void createTarget2() throws Exception {
      System.out.println(
          Class.forName(KeptTarget2.class.getName()).getDeclaredConstructor().newInstance());
    }
  }
}
