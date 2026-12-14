// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.desugar.lambdas;

import static com.android.tools.r8.utils.codeinspector.Matchers.isSynthetic;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.FoundMethodSubject;
import com.android.tools.r8.utils.internal.BooleanUtils;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

// Regression test for b/578038532.
@RunWith(Parameterized.class)
public class LambdaSyntheticDebugInfoTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameter(1)
  public CompilationMode mode;

  @Parameter(2)
  public boolean intermediate;

  @Parameters(name = "{0}, mode = {1}, intermediate = {2}")
  public static List<Object[]> data() {
    return buildParameters(
        getTestParameters().withNoneRuntime().build(),
        CompilationMode.values(),
        BooleanUtils.values());
  }

  @Test
  public void testD8() throws Exception {
    testForD8(Backend.DEX)
        .addInnerClasses(LambdaSyntheticDebugInfoTest.class)
        .setMinApi(AndroidApiLevel.R)
        .setMode(mode)
        .setIntermediate(intermediate)
        .collectSyntheticItems()
        .compile()
        .inspectWithSyntheticItems(
            (inspector, syntheticItems) -> {
              ClassSubject lambdaClass =
                  inspector.clazz(syntheticItems.syntheticLambdaClass(TestClass.class, 0));
              assertThat(lambdaClass, isSynthetic());

              FoundMethodSubject init =
                  lambdaClass.uniqueInstanceInitializer().asFoundMethodSubject();
              assertThat(init, isSynthetic());
              assertNull(init.getMethod().getCode().asDexCode().getDebugInfo());

              FoundMethodSubject run =
                  lambdaClass.uniqueMethodWithOriginalName("run").asFoundMethodSubject();
              assertFalse(run.isSynthetic());
              assertNull(run.getMethod().getCode().asDexCode().getDebugInfo());
            });
  }

  static class TestClass {
    static void call(Runnable r) {
      r.run();
    }

    public static void main(String[] args) {
      call(() -> System.out.println("hello"));
    }
  }
}
