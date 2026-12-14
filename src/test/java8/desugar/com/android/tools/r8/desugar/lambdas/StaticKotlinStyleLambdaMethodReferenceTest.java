// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.desugar.lambdas;

import static com.android.tools.r8.DiagnosticsMatcher.diagnosticException;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.utils.codeinspector.AssertUtils;
import java.nio.file.Path;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class StaticKotlinStyleLambdaMethodReferenceTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void testJvm() throws Exception {
    parameters.assumeJvmTestParameters();
    testForJvm(parameters)
        .addProgramClasses(Main.class, Target.class)
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("OK");
  }

  @Test
  public void testD8Together() throws Exception {
    parameters.assumeDexRuntime();
    AssertUtils.assertFailsCompilation(
        () ->
            testForD8(parameters)
                .addProgramClasses(Main.class, Target.class)
                .compileWithExpectedDiagnostics(
                    diagnostics ->
                        // TODO(b/595753117): Should not fail compilation.
                        diagnostics.assertErrorThatMatches(
                            diagnosticException(AssertionError.class)))
                .run(parameters.getRuntime(), Main.class)
                .assertSuccessWithOutputLines("OK"));
  }

  @Test
  public void testD8Classpath() throws Exception {
    parameters.assumeDexRuntime();
    Path targetDex = testForD8(parameters).addProgramClasses(Target.class).compile().writeToZip();
    AssertUtils.assertFailsCompilation(
        () ->
            testForD8(parameters)
                .addProgramClasses(Main.class)
                .addClasspathClasses(Target.class)
                .compileWithExpectedDiagnostics(
                    diagnostics ->
                        // TODO(b/595753117): Should not fail compilation.
                        diagnostics.assertErrorThatMatches(
                            diagnosticException(AssertionError.class)))
                .addRunClasspathFiles(targetDex)
                .run(parameters.getRuntime(), Main.class)
                .assertSuccessWithOutputLines("OK"));
  }

  @Test
  public void testR8() throws Exception {
    testForR8(parameters)
        .addProgramClasses(Main.class, Target.class)
        .addKeepMainRule(Main.class)
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("OK");
  }

  public static class Target {

    public static void work$lambda$0() {
      System.out.println("OK");
    }
  }

  public static class Main {

    public static void main(String[] args) {
      Runnable task = Target::work$lambda$0;
      task.run();
    }
  }
}
