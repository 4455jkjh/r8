// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.optimize.outliner;

import static com.android.tools.r8.DiagnosticsMatcher.diagnosticException;
import static com.android.tools.r8.DiagnosticsMatcher.diagnosticMessage;
import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.CoreMatchers.allOf;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.CompilationFailedException;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.R8TestCompileResultBase;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.TestRuntime;
import com.android.tools.r8.naming.retrace.StackTrace;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.InstructionSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class OutlineWithInlinedThrowingMethodTest extends TestBase {

  private static StackTrace expectedStackTrace;

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @BeforeClass
  public static void setup() throws Exception {
    // Get the expected stack trace by running on the JVM.
    expectedStackTrace =
        testForJvm(getStaticTemp())
            .addTestClasspath()
            .run(TestRuntime.CfRuntime.getSystemRuntime(), Main.class)
            .assertFailureWithErrorThatThrows(RuntimeException.class)
            .map(StackTrace::extractFromJvm);
    assertEquals(3, expectedStackTrace.getStackTraceLines().size());
    assertEquals("mix", expectedStackTrace.get(0).methodName);
    assertEquals("m1", expectedStackTrace.get(1).methodName);
    assertEquals("main", expectedStackTrace.get(2).methodName);
  }

  @Test
  public void test() throws Exception {
    R8TestCompileResultBase<?> compileResult =
        testForR8(parameters)
            .addInnerClasses(getClass())
            .addKeepMainRule(Main.class)
            .addKeepAttributeSourceFile()
            .addOptionsModification(
                options -> {
                  options.outline.threshold = 2;
                  options.outline.minSize = 3;
                })
            .collectSyntheticItems()
            .enableInliningAnnotations()
            .compile()
            .inspectWithSyntheticItems(
                (inspector, syntheticItems) -> {
                  ClassSubject helperClass = inspector.clazz(Helper.class);
                  assertThat(helperClass, isAbsent());

                  ClassSubject outlineClass =
                      inspector.clazz(syntheticItems.syntheticOutlineClass(Main.class, 0));
                  assertThat(outlineClass, isPresent());

                  MethodSubject outlineMethod = outlineClass.uniqueMethod();
                  assertThat(outlineMethod, isPresent());
                  assertTrue(
                      outlineMethod
                          .streamInstructions()
                          .filter(InstructionSubject::isInvoke)
                          .allMatch(
                              i ->
                                  i.getMethod()
                                      .getHolderType()
                                      .getTypeName()
                                      .equals(RuntimeException.class.getTypeName())));
                });

    compileResult
        .run(parameters.getRuntime(), Main.class)
        .assertFailureWithErrorThatThrows(RuntimeException.class)
        .inspectStackTrace(
            (stackTrace, inspector) -> {
              // TODO(b/591984380): Should equal expectedStackTrace with Helper.mix -> Main.m1 ->
              //  Main.main. Currently MappedPositionToClassNameMapperBuilder.canStripOuterFrame
              //  strips the synthetic outline frame and OutlineFixupBuilder fails to match outline
              //  positions, dropping the Helper.mix frame and producing a wrong line for Main.m1.
              assertNotEquals(expectedStackTrace, stackTrace);
              assertEquals(2, stackTrace.getStackTraceLines().size());
              // On CF, line 1 falls inside Main.m1's range (wrong line); on DEX, the outline PC
              // falls outside Main.m1's PC range so Main.m1 is not even retraced from its minified
              // name.
              assertEquals(
                  parameters.isCfRuntime()
                      ? "m1"
                      : inspector
                          .clazz(Main.class)
                          .uniqueMethodWithOriginalName("m1")
                          .getFinalName(),
                  stackTrace.get(0).methodName);
              assertNotEquals(expectedStackTrace.get(1).lineNumber, stackTrace.get(0).lineNumber);
              assertEquals("main", stackTrace.get(1).methodName);
              assertThat(compileResult.getProguardMap(), containsString("\"positions\":{}"));
            });
  }

  @Test
  public void testMovedOutline() {
    // TODO(b/591984380): Should not fail with AssertionError: Mapped outline positions is null.
    assertThrows(
        CompilationFailedException.class,
        () ->
            testForR8(parameters)
                .addInnerClasses(getClass())
                .addKeepMainRule(Main.class)
                .addKeepMethodRules(Main.class, "static long keepProto(long, long, int, int)")
                .addKeepAttributeLineNumberTable()
                .addKeepAttributeSourceFile()
                .addOptionsModification(
                    options -> {
                      options.outline.threshold = 2;
                      options.outline.minSize = 3;
                    })
                .enableInliningAnnotations()
                .compileWithExpectedDiagnostics(
                    diagnostics ->
                        diagnostics.assertErrorsMatch(
                            allOf(
                                diagnosticException(AssertionError.class),
                                diagnosticMessage(
                                    containsString("Mapped outline positions is null"))))));
  }

  static class Main {

    public static void main(String[] args) {
      int n = args.length;
      long c1 = n == 0 ? 0L : n + 3L;
      long c2 = n == 1 ? 0L : n + 6L;
      System.out.println(m1(n + 1, n + 2, c1));
      System.out.println(m2(n + 4, n + 5, c2));
    }

    @NeverInline
    static long m1(int a, int b, long c) {
      return Helper.mix(a + b, c) + c;
    }

    @NeverInline
    static long m2(int a, int b, long c) {
      return Helper.mix(a + b, c) + c;
    }

    static long keepProto(long c1, long c2, int a, int b) {
      return a + b + c1 + c2;
    }
  }

  public static class Helper {

    public static long mix(int x, long c) {
      int y = x ^ 0x9e3779b9;
      y = (y << 5) | (y >>> 27);
      y += x * 0x85ebca6b;
      y ^= (y << 13) | (y >>> 19);
      y *= 0xc2b2ae35;
      y ^= y >>> 16;
      y = (y << 7) | (y >>> 25);
      y += 0x27d4eb2f;
      y ^= (y << 11) | (y >>> 21);
      y *= 0x165667b1;
      y ^= y >>> 15;
      y = (y << 3) | (y >>> 29);
      y += x * 0x2c1b3c6d;
      y ^= (y << 17) | (y >>> 15);
      y *= 0x297a2d39;
      y ^= y >>> 14;
      y = (y << 9) | (y >>> 23);
      y += 0x1b56c4e9;
      y ^= (y << 6) | (y >>> 26);
      y *= 0x4cf5ad43;
      y ^= y >>> 16;
      if (c == 0L) {
        throw new RuntimeException("boom");
      }
      return y + c;
    }
  }
}
