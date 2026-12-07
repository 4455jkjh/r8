// Copyright (c) 2020, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.classmerging.horizontal;

import com.android.tools.r8.NeverClassInline;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.NoVerticalClassMerging;
import com.android.tools.r8.TestParameters;
import org.junit.Test;

public class ClassesDistinguishedByIndirectCheckCastToInterfaceTest
    extends HorizontalClassMergingTestBase {
  public ClassesDistinguishedByIndirectCheckCastToInterfaceTest(TestParameters parameters) {
    super(parameters);
  }

  @Test
  public void testR8() throws Exception {
    testForR8(parameters.getBackend())
        .addProgramClasses(I.class, A.class, B.class, Main.class)
        .addKeepMainRule(Main.class)
        // Since I has only a single instantiated implementor B, devirtualization and check-cast
        // narrowing rewrite (I) o into (B) o, allowing horizontal class merging to merge A and B.
        .addHorizontallyMergedClassesInspector(
            inspector ->
                inspector.assertIsCompleteMergeGroup(A.class, B.class).assertNoOtherClassesMerged())
        .enableNoVerticalClassMergingAnnotations()
        .enableInliningAnnotations()
        .enableNeverClassInliningAnnotations()
        .setMinApi(parameters)
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("fail", "bar");
  }

  @Test
  public void testR8MultipleImplementors() throws Exception {
    testForR8(parameters.getBackend())
        .addProgramClasses(I.class, A.class, B.class, C.class, MainMultipleImplementors.class)
        .addKeepMainRule(MainMultipleImplementors.class)
        // A cannot be merged with B and C because I is a runtime type check target, whereas B
        // and C both implement I and can be merged.
        .addHorizontallyMergedClassesInspector(
            inspector ->
                inspector.assertIsCompleteMergeGroup(B.class, C.class).assertNoOtherClassesMerged())
        .enableNoVerticalClassMergingAnnotations()
        .enableInliningAnnotations()
        .enableNeverClassInliningAnnotations()
        .setMinApi(parameters)
        .run(parameters.getRuntime(), MainMultipleImplementors.class)
        .assertSuccessWithOutputLines("fail", "bar", "baz");
  }

  @NoVerticalClassMerging
  @NeverClassInline
  public interface I {
    void bar();
  }

  @NeverClassInline
  public static class A {
    @NeverInline
    public void foo() {
      System.out.println("foo");
    }
  }

  @NeverClassInline
  public static class B implements I {
    @NeverInline
    public void bar() {
      System.out.println("bar");
    }
  }

  @NeverClassInline
  public static class C implements I {
    @NeverInline
    @Override
    public void bar() {
      System.out.println("baz");
    }
  }

  public static class Main {
    @NeverInline
    public static void checkObject(Object o) {
      try {
        I b = (I) o;
        b.bar();
      } catch (ClassCastException ex) {
        System.out.println("fail");
      }
    }

    public static void main(String[] args) {
      A a = new A();
      B b = new B();
      checkObject(a);
      checkObject(b);
    }
  }

  public static class MainMultipleImplementors {
    @NeverInline
    public static void checkObject(Object o) {
      try {
        I b = (I) o;
        b.bar();
      } catch (ClassCastException ex) {
        System.out.println("fail");
      }
    }

    public static void main(String[] args) {
      A a = new A();
      B b = new B();
      C c = new C();
      checkObject(a);
      checkObject(b);
      checkObject(c);
    }
  }
}
