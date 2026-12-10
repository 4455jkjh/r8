// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.optimize.checkcast;

import static org.hamcrest.CoreMatchers.containsString;

import com.android.tools.r8.SingleTestRunResult;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.TestRunResult;
import com.android.tools.r8.TestRuntime.CfVm;
import com.android.tools.r8.ir.optimize.checkcast.testclasses.SafeCheckCastBeforeProtectedAccessTestClasses.GrandParent;
import com.android.tools.r8.ir.optimize.checkcast.testclasses.SafeCheckCastBeforeProtectedAccessTestClasses.Parent;
import com.android.tools.r8.utils.internal.StringUtils;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

// Regression test for b/594831896.
@RunWith(Parameterized.class)
public class SafeCheckCastBeforeProtectedAccessTest extends TestBase {

  private static final String EXPECTED_INHERITED_METHOD =
      StringUtils.lines("inheritedProtectedMethod", "publicMethod");
  private static final String EXPECTED_DIRECT_METHOD =
      StringUtils.lines("directProtectedMethod", "publicMethod");
  private static final String EXPECTED_FIELD_GET = StringUtils.lines("42", "-1");
  private static final String EXPECTED_FIELD_PUT = StringUtils.lines("99", "42");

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
        .addProgramClasses(
            GrandParent.class,
            Parent.class,
            SubInheritedMethod.class,
            SubDirectMethod.class,
            SubFieldGet.class,
            SubFieldPut.class)
        .run(parameters.getRuntime(), SubInheritedMethod.class)
        .assertSuccessWithOutput(EXPECTED_INHERITED_METHOD);
    testForJvm(parameters)
        .addProgramClasses(GrandParent.class, Parent.class, SubDirectMethod.class)
        .run(parameters.getRuntime(), SubDirectMethod.class)
        .assertSuccessWithOutput(EXPECTED_DIRECT_METHOD);
    testForJvm(parameters)
        .addProgramClasses(GrandParent.class, Parent.class, SubFieldGet.class)
        .run(parameters.getRuntime(), SubFieldGet.class)
        .assertSuccessWithOutput(EXPECTED_FIELD_GET);
    testForJvm(parameters)
        .addProgramClasses(GrandParent.class, Parent.class, SubFieldPut.class)
        .run(parameters.getRuntime(), SubFieldPut.class)
        .assertSuccessWithOutput(EXPECTED_FIELD_PUT);
  }

  @Test
  public void testR8LibraryInheritedProtectedMethod() throws Exception {
    runR8LibrarySuperclassTest(SubInheritedMethod.class, EXPECTED_INHERITED_METHOD, false);
  }

  @Test
  public void testR8LibraryDirectProtectedMethod() throws Exception {
    runR8LibrarySuperclassTest(SubDirectMethod.class, EXPECTED_DIRECT_METHOD, false);
  }

  @Test
  public void testR8LibraryProtectedFieldGet() throws Exception {
    runR8LibrarySuperclassTest(SubFieldGet.class, EXPECTED_FIELD_GET, true);
  }

  @Test
  public void testR8LibraryProtectedFieldPut() throws Exception {
    runR8LibrarySuperclassTest(SubFieldPut.class, EXPECTED_FIELD_PUT, true);
  }

  @Test
  public void testR8ProgramInheritedProtectedMethod() throws Exception {
    runR8ProgramSuperclassTest(SubInheritedMethod.class, EXPECTED_INHERITED_METHOD, false);
  }

  @Test
  public void testR8ProgramDirectProtectedMethod() throws Exception {
    runR8ProgramSuperclassTest(SubDirectMethod.class, EXPECTED_DIRECT_METHOD, false);
  }

  @Test
  public void testR8ProgramProtectedFieldGet() throws Exception {
    runR8ProgramSuperclassTest(SubFieldGet.class, EXPECTED_FIELD_GET, true);
  }

  @Test
  public void testR8ProgramProtectedFieldPut() throws Exception {
    runR8ProgramSuperclassTest(SubFieldPut.class, EXPECTED_FIELD_PUT, true);
  }

  private void runR8LibrarySuperclassTest(
      Class<?> subClass, String expectedOutput, boolean isFieldAccess) throws Exception {
    testForR8(parameters)
        .addLibraryClasses(GrandParent.class, Parent.class)
        .addDefaultRuntimeLibrary(parameters)
        .addProgramClasses(subClass)
        .addKeepClassAndMembersRules(subClass)
        .compile()
        .addRunClasspathClasses(GrandParent.class, Parent.class)
        .run(parameters.getRuntime(), subClass)
        .apply(r -> assertBuggyRunResult(r, expectedOutput, isFieldAccess));
  }

  private void runR8ProgramSuperclassTest(
      Class<?> subClass, String expectedOutput, boolean isFieldAccess) throws Exception {
    testForR8(parameters)
        .addProgramClasses(GrandParent.class, Parent.class, subClass)
        .addKeepClassAndMembersRules(GrandParent.class, Parent.class, subClass)
        .compile()
        .run(parameters.getRuntime(), subClass)
        .apply(r -> assertBuggyRunResult(r, expectedOutput, isFieldAccess));
  }

  private void assertBuggyRunResult(
      TestRunResult<?> result, String expectedOutput, boolean isFieldAccess) {
    // TODO(b/594831896): TrivialCheckCastAndInstanceOfRemover drops the check-cast needed for
    //  JVM verification of cross-package protected member access (JVMS 4.10.1.8).
    result.applyIfCfRuntime(
        vm -> isFieldAccess && vm.isOlderThan(CfVm.JDK21),
        // Older HotSpot versions may SIGSEGV while formatting VerifyError for protected fields.
        SingleTestRunResult::assertFailure,
        vm -> true,
        r ->
            r.assertFailureWithErrorThatThrows(VerifyError.class)
                .assertFailureWithErrorThatMatches(containsString("Bad access to protected data")),
        // Succeeds on all DEX VMs.
        r -> r.assertSuccessWithOutput(expectedOutput));
  }

  public static class SubInheritedMethod extends Parent {

    static String call(Parent p) {
      if (p instanceof SubInheritedMethod) {
        return ((SubInheritedMethod) p).inheritedProtectedMethod();
      }
      return p.publicMethod();
    }

    public static void main(String[] args) {
      System.out.println(call(new SubInheritedMethod()));
      System.out.println(call(new Parent()));
    }
  }

  public static class SubDirectMethod extends Parent {

    static String call(Parent p) {
      if (p instanceof SubDirectMethod) {
        return ((SubDirectMethod) p).directProtectedMethod();
      }
      return p.publicMethod();
    }

    public static void main(String[] args) {
      System.out.println(call(new SubDirectMethod()));
      System.out.println(call(new Parent()));
    }
  }

  public static class SubFieldGet extends Parent {

    static int read(Parent p) {
      if (p instanceof SubFieldGet) {
        return ((SubFieldGet) p).field;
      }
      return -1;
    }

    public static void main(String[] args) {
      System.out.println(read(new SubFieldGet()));
      System.out.println(read(new Parent()));
    }
  }

  public static class SubFieldPut extends Parent {

    static void write(Parent p, int value) {
      if (p instanceof SubFieldPut) {
        ((SubFieldPut) p).field = value;
      }
    }

    public static void main(String[] args) {
      SubFieldPut sub = new SubFieldPut();
      write(sub, 99);
      System.out.println(sub.getField());
      Parent parent = new Parent();
      write(parent, 100);
      System.out.println(parent.getField());
    }
  }
}
