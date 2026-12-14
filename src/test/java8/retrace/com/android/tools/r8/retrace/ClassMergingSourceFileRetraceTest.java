// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.retrace;

import static com.android.tools.r8.naming.retrace.StackTrace.isSame;
import static com.android.tools.r8.naming.retrace.StackTrace.isSameExceptForFileName;
import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;

import com.android.tools.r8.JvmTestBuilder;
import com.android.tools.r8.NeverClassInline;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.NoHorizontalClassMerging;
import com.android.tools.r8.NoMethodStaticizing;
import com.android.tools.r8.R8TestCompileResultBase;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.TestRuntime;
import com.android.tools.r8.naming.retrace.StackTrace;
import java.io.IOException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class ClassMergingSourceFileRetraceTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void test() throws Exception {
    byte[][] transformedProgramClasses = getTransformedProgramClasses();
    JvmTestBuilder jvmTestBuilder =
        testForJvm(temp)
            .addProgramClasses(
                Main.class, InitialSub.class, HorizontalA.class, FinalSub1.class, FinalSub2.class)
            .addProgramClassFileData(transformedProgramClasses);
    R8TestCompileResultBase<?> compileResult =
        testForR8(parameters)
            .addProgramClasses(
                Main.class, InitialSub.class, HorizontalA.class, FinalSub1.class, FinalSub2.class)
            .addProgramClassFileData(transformedProgramClasses)
            .addKeepMainRule(Main.class)
            .addKeepAttributeSourceFile()
            .addKeepAttributeLineNumberTable()
            .enableInliningAnnotations()
            .enableNeverClassInliningAnnotations()
            .enableNoHorizontalClassMergingAnnotations()
            .enableNoMethodStaticizingAnnotations()
            .addVerticallyMergedClassesInspector(
                inspector ->
                    inspector
                        .assertMergedIntoSubtype(InitialBase.class)
                        .assertNoOtherClassesMerged())
            .addHorizontallyMergedClassesInspector(
                inspector ->
                    inspector
                        .assertMergedInto(HorizontalB.class, HorizontalA.class)
                        .assertIsCompleteMergeGroup(FinalSub1.class, FinalSub2.class)
                        .assertNoOtherClassesMerged())
            .compile()
            .inspect(
                inspector -> {
                  assertThat(inspector.clazz(InitialBase.class), isAbsent());
                  assertThat(inspector.clazz(HorizontalB.class), isAbsent());
                  assertThat(inspector.clazz(FinalBase.class), isAbsent());
                });

    checkMode(jvmTestBuilder, compileResult, "initial-vertical", true);
    // TODO(b/596862584): Flip to true once horizontal and final vertical class merging preserve
    // merged classes' SourceFile.
    checkMode(jvmTestBuilder, compileResult, "horizontal", false);
    checkMode(jvmTestBuilder, compileResult, "final-vertical", false);
  }

  private void checkMode(
      JvmTestBuilder jvmTestBuilder,
      R8TestCompileResultBase<?> compileResult,
      String mode,
      boolean expectSameSourceFile)
      throws Exception {
    StackTrace expectedStackTrace =
        jvmTestBuilder
            .run(TestRuntime.getDefaultCfRuntime(), Main.class, mode)
            .assertFailureWithErrorThatThrows(RuntimeException.class)
            .asSingleRuntimeResult()
            .getStackTrace();
    compileResult
        .run(parameters.getRuntime(), Main.class, mode)
        .assertFailureWithErrorThatThrows(RuntimeException.class)
        .inspectStackTrace(
            stackTrace -> {
              if (expectSameSourceFile) {
                assertThat(stackTrace, isSame(expectedStackTrace));
              } else {
                assertThat(stackTrace, isSameExceptForFileName(expectedStackTrace));
                assertThat(stackTrace, not(isSame(expectedStackTrace)));
              }
            });
  }

  private byte[][] getTransformedProgramClasses() throws IOException {
    return new byte[][] {
      transformer(InitialBase.class).setSourceFile("CustomInitialBase.java").transform(),
      transformer(HorizontalB.class).setSourceFile("CustomHorizontalB.java").transform(),
      transformer(FinalBase.class).setSourceFile("CustomFinalBase.java").transform()
    };
  }

  abstract static class InitialBase {
    final int x;

    InitialBase(int x) {
      this.x = x;
    }

    @NeverInline
    @NoMethodStaticizing
    void fail() {
      throw new RuntimeException("initial:" + x);
    }
  }

  @NeverClassInline
  @NoHorizontalClassMerging
  static class InitialSub extends InitialBase {
    InitialSub(int x) {
      super(x);
    }
  }

  @NeverClassInline
  static class HorizontalA {
    @NeverInline
    @NoMethodStaticizing
    void foo() {
      System.out.println("A");
    }
  }

  @NeverClassInline
  static class HorizontalB {
    @NeverInline
    @NoMethodStaticizing
    void foo() {
      throw new RuntimeException("horizontal");
    }
  }

  abstract static class FinalBase {
    final int x;

    FinalBase(int x) {
      this.x = x;
    }

    @NeverInline
    @NoMethodStaticizing
    void fail() {
      throw new RuntimeException("final:" + x);
    }
  }

  @NeverClassInline
  static class FinalSub1 extends FinalBase {
    FinalSub1(int x) {
      super(x);
    }

    @NeverInline
    @NoMethodStaticizing
    void print() {
      System.out.println("Sub1:" + x);
    }
  }

  @NeverClassInline
  static class FinalSub2 extends FinalBase {
    FinalSub2(int x) {
      super(x);
    }

    @NeverInline
    @NoMethodStaticizing
    void print() {
      System.out.println("Sub2:" + x);
    }
  }

  static class Main {
    public static void main(String[] args) {
      switch (args[0]) {
        case "initial-vertical":
          new InitialSub(args.length).fail();
          break;
        case "horizontal":
          new HorizontalA().foo();
          new HorizontalB().foo();
          break;
        case "final-vertical":
          FinalSub1 sub1 = new FinalSub1(args.length);
          FinalSub2 sub2 = new FinalSub2(args.length);
          sub1.print();
          sub2.print();
          sub1.fail();
          break;
        default:
          throw new IllegalArgumentException(args[0]);
      }
    }
  }
}
