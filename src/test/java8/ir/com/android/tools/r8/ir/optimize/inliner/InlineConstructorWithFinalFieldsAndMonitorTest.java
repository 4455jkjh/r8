// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.optimize.inliner;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsentIf;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;

import com.android.tools.r8.AlwaysInline;
import com.android.tools.r8.NeverClassInline;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.NoHorizontalClassMerging;
import com.android.tools.r8.R8TestCompileResult;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.TestRuntime.DexRuntime;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.ToolHelper.DexVm;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class InlineConstructorWithFinalFieldsAndMonitorTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void test() throws Exception {
    R8TestCompileResult compileResult =
        testForR8(parameters.getBackend())
            .addInnerClasses(getClass())
            // Use most recent android.jar so that VarHandle and android.os.Build$VERSION are
            // present.
            .applyIf(
                parameters.isDexRuntime(),
                testBuilder -> testBuilder.addLibraryFiles(ToolHelper.getMostRecentAndroidJar()))
            .addKeepMainRule(Main.class)
            .enableAlwaysInliningAnnotations()
            .enableInliningAnnotations()
            .enableNeverClassInliningAnnotations()
            .enableNoHorizontalClassMergingAnnotations()
            .setMinApi(parameters)
            .compile()
            .inspect(
                inspector -> {
                  boolean canInline = parameters.canInlineConstructorsWithFinalFields();
                  ClassSubject singleExitClass =
                      inspector.clazz(SingleExitSynchronizedConstructor.class);
                  assertThat(singleExitClass, isPresent());
                  assertThat(singleExitClass.init("int"), isAbsentIf(canInline));

                  ClassSubject multiExitClass =
                      inspector.clazz(MultiExitSynchronizedConstructor.class);
                  assertThat(multiExitClass, isPresent());
                  assertThat(multiExitClass.init("int", "boolean"), isAbsentIf(canInline));

                  ClassSubject callerSyncClass = inspector.clazz(CallerSynchronizedTarget.class);
                  assertThat(callerSyncClass, isPresent());
                  assertThat(callerSyncClass.init("int"), isAbsentIf(canInline));
                });

    if (parameters.isDexRuntime()) {
      compileResult.runDex2Oat(parameters.getRuntime()).assertNoLockVerificationErrors();
      compileResult
          .runDex2Oat(new DexRuntime(DexVm.Version.LATEST_DEX2OAT))
          .assertNoLockVerificationErrors();
    }

    compileResult
        .run(parameters.getRuntime(), Main.class, "10", "20", "30")
        .assertSuccessWithOutputLines("10", "20", "30");
  }

  @NeverClassInline
  @NoHorizontalClassMerging
  static class SingleExitSynchronizedConstructor {

    final int x;

    @AlwaysInline
    SingleExitSynchronizedConstructor(int x) {
      synchronized (this) {
        this.x = x;
      }
    }

    @Override
    public String toString() {
      return Integer.toString(x);
    }
  }

  @NeverClassInline
  @NoHorizontalClassMerging
  static class MultiExitSynchronizedConstructor {

    final int x;

    @AlwaysInline
    MultiExitSynchronizedConstructor(int x, boolean flag) {
      if (flag) {
        synchronized (this) {
          this.x = x;
          return;
        }
      }
      synchronized (this) {
        this.x = x + 1;
      }
    }

    @Override
    public String toString() {
      return Integer.toString(x);
    }
  }

  @NeverClassInline
  @NoHorizontalClassMerging
  static class CallerSynchronizedTarget {

    final int x;

    @AlwaysInline
    CallerSynchronizedTarget(int x) {
      this.x = x;
    }

    @Override
    public String toString() {
      return Integer.toString(x);
    }
  }

  static class Main {

    private static final Object LOCK = new Object();

    @NeverInline
    static SingleExitSynchronizedConstructor createSingleExit(int x) {
      return new SingleExitSynchronizedConstructor(x);
    }

    @NeverInline
    static MultiExitSynchronizedConstructor createMultiExit(int x, boolean flag) {
      return new MultiExitSynchronizedConstructor(x, flag);
    }

    @NeverInline
    static CallerSynchronizedTarget createInCallerSync(int x) {
      synchronized (LOCK) {
        return new CallerSynchronizedTarget(x);
      }
    }

    public static void main(String[] args) {
      System.out.println(createSingleExit(Integer.parseInt(args[0])));
      System.out.println(createMultiExit(Integer.parseInt(args[1]), args.length > 0));
      System.out.println(createInCallerSync(Integer.parseInt(args[2])));
    }
  }
}
