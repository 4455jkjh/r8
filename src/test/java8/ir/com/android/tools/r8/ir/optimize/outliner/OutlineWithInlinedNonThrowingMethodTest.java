// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.optimize.outliner;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.synthesis.SyntheticItemsTestUtils;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.codeinspector.InstructionSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class OutlineWithInlinedNonThrowingMethodTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void test() throws Exception {
    testForR8(parameters)
        .addInnerClasses(getClass())
        .addKeepMainRule(Main.class)
        .addOptionsModification(
            options -> {
              options.outline.threshold = 2;
              options.outline.minSize = 3;
            })
        .collectSyntheticItems()
        .enableInliningAnnotations()
        .compile()
        .inspectWithSyntheticItems(this::verifyOutline)
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("-2080761241", "1817038922");
  }

  @Test
  public void testMovedOutline() throws Exception {
    testForR8(parameters)
        .addInnerClasses(getClass())
        .addKeepMainRule(Main.class)
        .addKeepMethodRules(Main.class, "static int keepProto(int, int, int)")
        .addKeepAttributeLineNumberTable()
        .addKeepAttributeSourceFile()
        .addOptionsModification(
            options -> {
              options.outline.threshold = 2;
              options.outline.minSize = 3;
            })
        .collectSyntheticItems()
        .enableInliningAnnotations()
        .compile()
        .inspectWithSyntheticItems(this::verifyOutline)
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("-2080761241", "1817038922");
  }

  private void verifyOutline(CodeInspector inspector, SyntheticItemsTestUtils syntheticItems) {
    ClassSubject helperClass = inspector.clazz(Helper.class);
    assertThat(helperClass, isAbsent());

    ClassSubject outlineClass =
        inspector.clazz(syntheticItems.syntheticOutlineClass(Main.class, 0));
    assertThat(outlineClass, isPresent());

    MethodSubject outlineMethod = outlineClass.uniqueMethod();
    assertThat(outlineMethod, isPresent());
    assertTrue(outlineMethod.streamInstructions().noneMatch(InstructionSubject::isInvoke));
  }

  static class Main {

    public static void main(String[] args) {
      int n = args.length;
      System.out.println(m1(n + 1, n + 2));
      System.out.println(m2(n + 3, n + 4));
    }

    @NeverInline
    static int m1(int a, int b) {
      return Helper.mix(a + b) + 1;
    }

    @NeverInline
    static int m2(int a, int b) {
      return Helper.mix(a + b) + 1;
    }

    static int keepProto(int c, int a, int b) {
      return a + b + c;
    }
  }

  public static class Helper {

    public static int mix(int x) {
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
      return y ^ (y >>> 16);
    }
  }
}
