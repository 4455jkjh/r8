// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.optimize.checkcast;

import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ir.optimize.checkcast.testclasses.SafeCheckCastBeforeProtectedAccessTestClasses.GrandParent;
import com.android.tools.r8.ir.optimize.checkcast.testclasses.SafeCheckCastBeforeProtectedAccessTestClasses.Parent;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.codeinspector.InstructionSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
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
  private static final String EXPECTED_OBJECT_CLONE = StringUtils.lines("cloned", "other");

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
    testForJvm(parameters)
        .addProgramClasses(SubObjectClone.class)
        .run(parameters.getRuntime(), SubObjectClone.class)
        .assertSuccessWithOutput(EXPECTED_OBJECT_CLONE);
  }

  @Test
  public void testR8LibraryInheritedProtectedMethod() throws Exception {
    runR8LibrarySuperclassTest(SubInheritedMethod.class, "call", EXPECTED_INHERITED_METHOD);
  }

  @Test
  public void testR8LibraryDirectProtectedMethod() throws Exception {
    runR8LibrarySuperclassTest(SubDirectMethod.class, "call", EXPECTED_DIRECT_METHOD);
  }

  @Test
  public void testR8LibraryProtectedFieldGet() throws Exception {
    runR8LibrarySuperclassTest(SubFieldGet.class, "read", EXPECTED_FIELD_GET);
  }

  @Test
  public void testR8LibraryProtectedFieldPut() throws Exception {
    runR8LibrarySuperclassTest(SubFieldPut.class, "write", EXPECTED_FIELD_PUT);
  }

  @Test
  public void testR8ObjectClone() throws Exception {
    testForR8(parameters)
        .addProgramClasses(SubObjectClone.class)
        .addKeepClassAndMembersRules(SubObjectClone.class)
        .allowAccessModification()
        .addKeepRules("-repackageclasses")
        .compile()
        .inspect(inspector -> assertCheckCast(inspector, SubObjectClone.class, "cloneIfSub"))
        .run(parameters.getRuntime(), SubObjectClone.class)
        .assertSuccessWithOutput(EXPECTED_OBJECT_CLONE);
  }

  @Test
  public void testR8ProgramInheritedProtectedMethod() throws Exception {
    runR8ProgramSuperclassTest(SubInheritedMethod.class, "call", EXPECTED_INHERITED_METHOD);
  }

  @Test
  public void testR8ProgramDirectProtectedMethod() throws Exception {
    runR8ProgramSuperclassTest(SubDirectMethod.class, "call", EXPECTED_DIRECT_METHOD);
  }

  @Test
  public void testR8ProgramProtectedFieldGet() throws Exception {
    runR8ProgramSuperclassTest(SubFieldGet.class, "read", EXPECTED_FIELD_GET);
  }

  @Test
  public void testR8ProgramProtectedFieldPut() throws Exception {
    runR8ProgramSuperclassTest(SubFieldPut.class, "write", EXPECTED_FIELD_PUT);
  }

  private void runR8LibrarySuperclassTest(
      Class<?> subClass, String methodName, String expectedOutput) throws Exception {
    testForR8(parameters)
        .addLibraryClasses(GrandParent.class, Parent.class)
        .addDefaultRuntimeLibrary(parameters)
        .addProgramClasses(subClass)
        .addKeepClassAndMembersRules(subClass)
        .compile()
        .inspect(inspector -> assertCheckCast(inspector, subClass, methodName))
        .addRunClasspathClasses(GrandParent.class, Parent.class)
        .run(parameters.getRuntime(), subClass)
        .assertSuccessWithOutput(expectedOutput);
  }

  private void runR8ProgramSuperclassTest(
      Class<?> subClass, String methodName, String expectedOutput) throws Exception {
    testForR8(parameters)
        .addProgramClasses(GrandParent.class, Parent.class, subClass)
        .addKeepClassAndMembersRules(GrandParent.class, Parent.class, subClass)
        .compile()
        .inspect(inspector -> assertCheckCast(inspector, subClass, methodName))
        .run(parameters.getRuntime(), subClass)
        .assertSuccessWithOutput(expectedOutput);
  }

  private void assertCheckCast(CodeInspector inspector, Class<?> clazz, String methodName) {
    ClassSubject classSubject = inspector.clazz(clazz);
    assertThat(classSubject, isPresent());
    MethodSubject methodSubject = classSubject.uniqueMethodWithOriginalName(methodName);
    assertThat(methodSubject, isPresent());
    assertEquals(
        "Unexpected check-cast presence in " + clazz.getSimpleName() + "." + methodName,
        parameters.isCfRuntime(),
        methodSubject.streamInstructions().anyMatch(InstructionSubject::isCheckCast));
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

  public static class SubObjectClone implements Cloneable {

    static String cloneIfSub(Object o) throws CloneNotSupportedException {
      if (o instanceof SubObjectClone) {
        return ((SubObjectClone) o).clone() != null ? "cloned" : "null";
      }
      return "other";
    }

    public static void main(String[] args) throws CloneNotSupportedException {
      System.out.println(cloneIfSub(new SubObjectClone()));
      System.out.println(cloneIfSub(new Object()));
    }
  }
}
