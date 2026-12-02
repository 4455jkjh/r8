// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.optimize.checkcast;

import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.NeverClassInline;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.NoHorizontalClassMerging;
import com.android.tools.r8.NoUnusedInterfaceRemoval;
import com.android.tools.r8.NoVerticalClassMerging;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.codeinspector.InstructionSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.android.tools.r8.utils.internal.StringUtils;
import java.nio.file.Path;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class SafeCheckCastToInterfaceWithObjectUseTest extends TestBase {

  private static final String EXPECTED_OUTPUT =
      StringUtils.lines(
          "not-sub",
          "not-sub",
          "not-sub",
          "true",
          "SubImpl1.request:42",
          "SubImpl1.onPause",
          "SubImpl1.request:42",
          "SubImpl1.request:42",
          "true",
          "true",
          "SubImpl2.request:42",
          "SubImpl2.onPause",
          "SubImpl2.request:42",
          "SubImpl2.request:42",
          "true",
          "not-both",
          "DualImpl1.m1",
          "DualImpl1.m2",
          "DualImpl2.m1",
          "DualImpl2.m2");

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void testR8() throws Exception {
    testForR8(parameters)
        .addInnerClasses(getClass())
        .addKeepMainRule(Main.class)
        .enableInliningAnnotations()
        .enableNeverClassInliningAnnotations()
        .enableNoHorizontalClassMergingAnnotations()
        .enableNoUnusedInterfaceRemovalAnnotations()
        .enableNoVerticalClassMergingAnnotations()
        .compile()
        .inspect(this::inspectCheckCasts)
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutput(EXPECTED_OUTPUT);
  }

  @Test
  public void testR8Recompilation() throws Exception {
    Path cfZip =
        testForR8(Backend.CF)
            .addInnerClasses(getClass())
            .addKeepMainRule(Main.class)
            .enableInliningAnnotations()
            .enableNeverClassInliningAnnotations()
            .enableNoHorizontalClassMergingAnnotations()
            .enableNoUnusedInterfaceRemovalAnnotations()
            .enableNoVerticalClassMergingAnnotations()
            .compile()
            .inspect(this::inspectCheckCasts)
            .writeToZip();
    testForR8(parameters)
        .addProgramFiles(cfZip)
        .addKeepMainRule(Main.class)
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutput(EXPECTED_OUTPUT);
  }

  private void inspectCheckCasts(CodeInspector inspector) {
    ClassSubject mainClass = inspector.clazz(Main.class);
    assertThat(mainClass, isPresent());
    for (String methodName :
        new String[] {
          "testObjectThenSubInterface",
          "testSuperInterfaceThenSubInterface",
          "testSubInterfaceThenObject",
          "testUnrelatedInterfaces"
        }) {
      MethodSubject method = mainClass.uniqueMethodWithOriginalName(methodName);
      assertThat(method, isPresent());
      assertTrue(
          "Expected check-cast in " + methodName,
          method.streamInstructions().anyMatch(InstructionSubject::isCheckCast));
    }
  }

  @NoVerticalClassMerging
  interface SuperInterface {
    void onPause();
  }

  @NoVerticalClassMerging
  interface SubInterface extends SuperInterface {
    void request(int x);
  }

  @NeverClassInline
  @NoHorizontalClassMerging
  @NoVerticalClassMerging
  static class OnlySuper implements SuperInterface {
    @NeverInline
    @Override
    public void onPause() {
      System.out.println("OnlySuper.onPause");
    }
  }

  @NeverClassInline
  @NoHorizontalClassMerging
  @NoVerticalClassMerging
  static class SubImpl1 implements SubInterface {
    @NeverInline
    @Override
    public void onPause() {
      System.out.println("SubImpl1.onPause");
    }

    @NeverInline
    @Override
    public void request(int x) {
      System.out.println("SubImpl1.request:" + x);
    }
  }

  @NeverClassInline
  @NoHorizontalClassMerging
  @NoVerticalClassMerging
  static class SubImpl2 implements SubInterface {
    @NeverInline
    @Override
    public void onPause() {
      System.out.println("SubImpl2.onPause");
    }

    @NeverInline
    @Override
    public void request(int x) {
      System.out.println("SubImpl2.request:" + x);
    }
  }

  @NoVerticalClassMerging
  interface I1 {
    void m1();
  }

  @NoVerticalClassMerging
  interface I2 {
    void m2();
  }

  @NoUnusedInterfaceRemoval
  @NoVerticalClassMerging
  interface Both extends I1, I2 {}

  @NeverClassInline
  @NoHorizontalClassMerging
  @NoVerticalClassMerging
  static class OnlyI1 implements I1 {
    @NeverInline
    @Override
    public void m1() {
      System.out.println("OnlyI1.m1");
    }
  }

  @NeverClassInline
  @NoHorizontalClassMerging
  @NoVerticalClassMerging
  static class DualImpl1 implements Both {
    @NeverInline
    @Override
    public void m1() {
      System.out.println("DualImpl1.m1");
    }

    @NeverInline
    @Override
    public void m2() {
      System.out.println("DualImpl1.m2");
    }
  }

  @NeverClassInline
  @NoHorizontalClassMerging
  @NoVerticalClassMerging
  static class DualImpl2 implements Both {
    @NeverInline
    @Override
    public void m1() {
      System.out.println("DualImpl2.m1");
    }

    @NeverInline
    @Override
    public void m2() {
      System.out.println("DualImpl2.m2");
    }
  }

  public static class Main {

    @NeverInline
    static void consumeObject(Object o) {
      System.out.println(o != null);
    }

    @NeverInline
    static void testObjectThenSubInterface(SuperInterface adapter) {
      if (!(adapter instanceof SubInterface)) {
        System.out.println("not-sub");
        return;
      }
      SubInterface sub = (SubInterface) adapter;
      System.out.println(sub.getClass().getName().length() > 0);
      sub.request(42);
    }

    @NeverInline
    static void testSuperInterfaceThenSubInterface(SuperInterface adapter) {
      if (!(adapter instanceof SubInterface)) {
        System.out.println("not-sub");
        return;
      }
      SubInterface sub = (SubInterface) adapter;
      sub.onPause();
      sub.request(42);
    }

    @NeverInline
    static void testSubInterfaceThenObject(SuperInterface adapter) {
      if (!(adapter instanceof SubInterface)) {
        System.out.println("not-sub");
        return;
      }
      SubInterface sub = (SubInterface) adapter;
      sub.request(42);
      consumeObject(sub);
    }

    @NeverInline
    static void testUnrelatedInterfaces(I1 x) {
      if (!(x instanceof Both)) {
        System.out.println("not-both");
        return;
      }
      Both b = (Both) x;
      b.m1();
      b.m2();
    }

    public static void main(String[] args) {
      SuperInterface[] adapters =
          new SuperInterface[] {new OnlySuper(), new SubImpl1(), new SubImpl2()};
      for (SuperInterface adapter : adapters) {
        testObjectThenSubInterface(adapter);
        testSuperInterfaceThenSubInterface(adapter);
        testSubInterfaceThenObject(adapter);
      }
      I1[] items = new I1[] {new OnlyI1(), new DualImpl1(), new DualImpl2()};
      for (I1 item : items) {
        testUnrelatedInterfaces(item);
      }
    }
  }
}
