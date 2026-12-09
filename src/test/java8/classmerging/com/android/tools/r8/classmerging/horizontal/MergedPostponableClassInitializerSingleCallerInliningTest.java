// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.classmerging.horizontal;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static org.hamcrest.MatcherAssert.assertThat;

import com.android.tools.r8.NeverClassInline;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class MergedPostponableClassInitializerSingleCallerInliningTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void test() throws Exception {
    testForR8(parameters.getBackend())
        .addInnerClasses(getClass())
        .addKeepMainRule(Main.class)
        .addHorizontallyMergedClassesInspector(
            inspector ->
                inspector.assertIsCompleteMergeGroup(A.class, B.class).assertNoOtherClassesMerged())
        .enableInliningAnnotations()
        .enableNeverClassInliningAnnotations()
        .setMinApi(parameters)
        .compile()
        .inspect(
            inspector -> {
              assertThat(inspector.clazz(A.class), isAbsent());
              assertThat(inspector.clazz(B.class), isAbsent());
            })
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("A1", "A2", "A3", "A4", "A5", "B1", "B2", "B3", "B4", "B5");
  }

  static class Main {

    static boolean alwaysFalse;

    public static void main(String[] args) {
      if (alwaysFalse()) {
        alwaysFalse = true;
      }
      A.f();
      B.g();
      if (alwaysFalse) {
        deadCaller();
      }
    }

    static boolean alwaysFalse() {
      return false;
    }

    @NeverInline
    static void deadCaller() {
      System.out.println(A.INSTANCE);
      System.out.println(B.INSTANCE);
      A.f();
      A.f();
      A.f();
      B.g();
      B.g();
      B.g();
    }
  }

  @NeverClassInline
  static class A {

    static final A INSTANCE = new A();

    static void f() {
      System.out.println("A1");
      System.out.println("A2");
      System.out.println("A3");
      System.out.println("A4");
      System.out.println("A5");
    }
  }

  @NeverClassInline
  static class B {

    static final B INSTANCE = new B();

    static void g() {
      System.out.println("B1");
      System.out.println("B2");
      System.out.println("B3");
      System.out.println("B4");
      System.out.println("B5");
    }
  }
}
