// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.classmerging.horizontal;

import static com.android.tools.r8.DiagnosticsMatcher.diagnosticException;

import com.android.tools.r8.KeepConstantArguments;
import com.android.tools.r8.NeverClassInline;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.NeverPropagateValue;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.utils.codeinspector.AssertUtils;
import org.junit.Test;

public class EquivalentConstructorPermutationCollisionTest extends HorizontalClassMergingTestBase {

  public EquivalentConstructorPermutationCollisionTest(TestParameters parameters) {
    super(parameters);
  }

  @Test
  public void testJvm() throws Exception {
    parameters.assumeJvmTestParameters();
    testForJvm(parameters)
        .addInnerClasses(getClass())
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("A:D:false", "A:D:true", "B:b1:true", "C");
  }

  @Test
  public void testR8() throws Exception {
    AssertUtils.assertFailsCompilationIf(
        parameters.isCfRuntime(),
        () ->
            testForR8(parameters)
                .addInnerClasses(getClass())
                .addKeepMainRule(Main.class)
                .addHorizontallyMergedClassesInspector(
                    inspector ->
                        inspector
                            .assertIsCompleteMergeGroup(A.class, B.class)
                            .assertIsCompleteMergeGroup(C.class, D.class)
                            .assertNoOtherClassesMerged())
                .enableConstantArgumentAnnotations()
                .enableInliningAnnotations()
                .enableMemberValuePropagationAnnotations()
                .enableNeverClassInliningAnnotations()
                .compileWithExpectedDiagnostics(
                    diagnostics -> {
                      if (parameters.isCfRuntime()) {
                        diagnostics.assertErrorThatMatches(
                            diagnosticException(AssertionError.class));
                      } else {
                        diagnostics.assertNoMessages();
                      }
                    })
                .run(parameters.getRuntime(), Main.class)
                // TODO(b/595561286): Should succeed with output lines "A:D:false", "A:D:true",
                //  "B:b1:true", "C".
                .assertFailureWithErrorThatThrows(VerifyError.class));
  }

  static class Main {

    public static void main(String[] args) {
      boolean flag = args.length == 0;
      System.out.println(new A(new D()));
      System.out.println(new A(new D(), flag));
      System.out.println(new B(flag ? "b1" : "b2", flag));
      System.out.println(new C());
    }
  }

  @NeverClassInline
  static class A {

    @NeverPropagateValue private final boolean aFlag;
    @NeverPropagateValue private final D zAlias;

    @KeepConstantArguments
    @NeverInline
    A(D alias) {
      this(alias, false);
    }

    @KeepConstantArguments
    @NeverInline
    A(D alias, boolean flag) {
      this.zAlias = alias;
      this.aFlag = flag;
    }

    @Override
    public String toString() {
      return "A:" + zAlias + ":" + aFlag;
    }
  }

  @NeverClassInline
  static class B {

    @NeverPropagateValue private final boolean aFlag;
    @NeverPropagateValue private final String zOther;

    @KeepConstantArguments
    @NeverInline
    B(String other, boolean flag) {
      this.zOther = other;
      this.aFlag = flag;
    }

    @Override
    public String toString() {
      return "B:" + zOther + ":" + aFlag;
    }
  }

  static class ParamBase {}

  @NeverClassInline
  static class C extends ParamBase {

    @Override
    public String toString() {
      return "C";
    }
  }

  @NeverClassInline
  static class D extends ParamBase {

    @Override
    public String toString() {
      return "D";
    }
  }
}
