// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.optimize.virtualmethodhoisting;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isAbstract;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.objectweb.asm.Opcodes.ACC_ABSTRACT;
import static org.objectweb.asm.Opcodes.ACC_PUBLIC;
import static org.objectweb.asm.Opcodes.ACC_STATIC;
import static org.objectweb.asm.Opcodes.ACC_SUPER;
import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.ARRAYLENGTH;
import static org.objectweb.asm.Opcodes.DUP;
import static org.objectweb.asm.Opcodes.GETSTATIC;
import static org.objectweb.asm.Opcodes.GOTO;
import static org.objectweb.asm.Opcodes.IADD;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.IFNE;
import static org.objectweb.asm.Opcodes.ILOAD;
import static org.objectweb.asm.Opcodes.INVOKESPECIAL;
import static org.objectweb.asm.Opcodes.INVOKEVIRTUAL;
import static org.objectweb.asm.Opcodes.IRETURN;
import static org.objectweb.asm.Opcodes.ISTORE;
import static org.objectweb.asm.Opcodes.ISUB;
import static org.objectweb.asm.Opcodes.NEW;
import static org.objectweb.asm.Opcodes.PUTSTATIC;
import static org.objectweb.asm.Opcodes.RETURN;
import static org.objectweb.asm.Opcodes.V1_8;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;

/**
 * Regression test for concurrent method resolution racing with MethodCollection mutations and
 * DexEncodedMethod.setObsolete() in VirtualMethodHoister.
 */
@RunWith(Parameterized.class)
public class VirtualMethodHoistingConcurrentResolutionTest extends TestBase {

  private static final int NUM_HIERARCHIES = 8;
  private static final int METHODS_PER_HIERARCHY = 32;
  private static final int CROSS_CALLS_PER_METHOD = 4;

  private static final String MAIN_NAME = "test.Main";
  private static final String MAIN_INTERNAL = "test/Main";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withDefaultRuntimes().withMaximumApiLevel().build();
  }

  @Test
  public void test() throws Exception {
    int expectedSum = 0;
    for (int i = 0; i < NUM_HIERARCHIES; i++) {
      for (int m = 0; m < METHODS_PER_HIERARCHY; m++) {
        expectedSum += i + m;
      }
    }
    testForR8(parameters)
        .addProgramClassFileData(generateProgramClasses())
        .addKeepMainRule(MAIN_NAME)
        .addNoHorizontalClassMergingRule("test.*")
        .addNoVerticalClassMergingRule("test.*")
        .addOptionsModification(
            options -> {
              options.inlinerOptions().enableInlining = false;
              options.enableClassInlining = false;
            })
        .addVirtualMethodHoisterInspector(inspector -> {})
        .compile()
        .inspect(this::inspect)
        .run(parameters.getRuntime(), MAIN_NAME)
        .assertSuccessWithOutputLines(Integer.toString(expectedSum));
  }

  private void inspect(CodeInspector inspector) {
    for (int i = 0; i < NUM_HIERARCHIES; i++) {
      ClassSubject baseClass = inspector.clazz("test.Base" + i);
      assertThat(baseClass, isPresent());
      ClassSubject aClass = inspector.clazz("test.A" + i);
      assertThat(aClass, isPresent());
      ClassSubject bClass = inspector.clazz("test.B" + i);
      assertThat(bClass, isPresent());
      for (int m = 0; m < METHODS_PER_HIERARCHY; m++) {
        String methodName = "m" + m;
        MethodSubject baseMethod = baseClass.uniqueMethodWithOriginalName(methodName);
        assertThat(baseMethod, isPresent());
        assertThat(baseMethod, not(isAbstract()));
        // Exactly one of A<i> or B<i> had its implementation hoisted to Base<i>.
        MethodSubject aMethod = aClass.uniqueMethodWithOriginalName(methodName);
        MethodSubject bMethod = bClass.uniqueMethodWithOriginalName(methodName);
        if (aMethod.isAbsent()) {
          assertThat(bMethod, isPresent());
        } else {
          assertThat(bMethod, isAbsent());
        }
      }
    }
  }

  private static String baseInternal(int i) {
    return "test/Base" + i;
  }

  private static String baseDescriptor(int i) {
    return "L" + baseInternal(i) + ";";
  }

  private static String aInternal(int i) {
    return "test/A" + i;
  }

  private static String bInternal(int i) {
    return "test/B" + i;
  }

  private static List<byte[]> generateProgramClasses() {
    List<byte[]> classes = new ArrayList<>(NUM_HIERARCHIES * 3 + 1);
    for (int i = 0; i < NUM_HIERARCHIES; i++) {
      classes.add(generateBaseClass(i));
      classes.add(generateAClass(i));
      classes.add(generateBClass(i));
    }
    classes.add(generateMainClass());
    return classes;
  }

  private static void emitDefaultConstructor(ClassWriter cw, String superInternal) {
    MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
    mv.visitCode();
    mv.visitVarInsn(ALOAD, 0);
    mv.visitMethodInsn(INVOKESPECIAL, superInternal, "<init>", "()V", false);
    mv.visitInsn(RETURN);
    mv.visitMaxs(0, 0);
    mv.visitEnd();
  }

  private static byte[] generateBaseClass(int i) {
    ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
    cw.visit(
        V1_8,
        ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER,
        baseInternal(i),
        null,
        "java/lang/Object",
        null);
    emitDefaultConstructor(cw, "java/lang/Object");
    for (int m = 0; m < METHODS_PER_HIERARCHY; m++) {
      MethodVisitor mv = cw.visitMethod(ACC_PUBLIC | ACC_ABSTRACT, "m" + m, "(I)I", null, null);
      mv.visitEnd();
    }
    cw.visitEnd();
    return cw.toByteArray();
  }

  private static byte[] generateAClass(int i) {
    ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
    cw.visit(V1_8, ACC_PUBLIC | ACC_SUPER, aInternal(i), null, baseInternal(i), null);
    emitDefaultConstructor(cw, baseInternal(i));
    for (int m = 0; m < METHODS_PER_HIERARCHY; m++) {
      MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "m" + m, "(I)I", null, null);
      mv.visitCode();
      Label nonZero = new Label();
      mv.visitVarInsn(ILOAD, 1);
      mv.visitJumpInsn(IFNE, nonZero);
      mv.visitLdcInsn(i + m);
      mv.visitInsn(IRETURN);

      mv.visitLabel(nonZero);
      mv.visitInsn(ICONST_0);
      mv.visitVarInsn(ISTORE, 2);
      for (int k = 1; k <= CROSS_CALLS_PER_METHOD; k++) {
        int target = (i + k) % NUM_HIERARCHIES;
        mv.visitVarInsn(ILOAD, 2);
        mv.visitFieldInsn(GETSTATIC, MAIN_INTERNAL, "b" + target, baseDescriptor(target));
        mv.visitVarInsn(ILOAD, 1);
        mv.visitInsn(ICONST_1);
        mv.visitInsn(ISUB);
        mv.visitMethodInsn(INVOKEVIRTUAL, baseInternal(target), "m" + m, "(I)I", false);
        mv.visitInsn(IADD);
        mv.visitVarInsn(ISTORE, 2);
      }
      mv.visitVarInsn(ILOAD, 2);
      mv.visitInsn(IRETURN);
      mv.visitMaxs(0, 0);
      mv.visitEnd();
    }
    cw.visitEnd();
    return cw.toByteArray();
  }

  private static byte[] generateBClass(int i) {
    ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
    cw.visit(V1_8, ACC_PUBLIC | ACC_SUPER, bInternal(i), null, baseInternal(i), null);
    emitDefaultConstructor(cw, baseInternal(i));
    for (int m = 0; m < METHODS_PER_HIERARCHY; m++) {
      MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "m" + m, "(I)I", null, null);
      mv.visitCode();
      mv.visitLdcInsn(i + m + 1000);
      mv.visitVarInsn(ILOAD, 1);
      mv.visitInsn(IADD);
      mv.visitInsn(IRETURN);
      mv.visitMaxs(0, 0);
      mv.visitEnd();
    }
    cw.visitEnd();
    return cw.toByteArray();
  }

  private static byte[] generateMainClass() {
    ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
    cw.visit(V1_8, ACC_PUBLIC | ACC_SUPER, MAIN_INTERNAL, null, "java/lang/Object", null);
    emitDefaultConstructor(cw, "java/lang/Object");
    for (int i = 0; i < NUM_HIERARCHIES; i++) {
      cw.visitField(ACC_PUBLIC | ACC_STATIC, "b" + i, baseDescriptor(i), null, null).visitEnd();
    }
    MethodVisitor mv =
        cw.visitMethod(ACC_PUBLIC | ACC_STATIC, "main", "([Ljava/lang/String;)V", null, null);
    mv.visitCode();
    for (int i = 0; i < NUM_HIERARCHIES; i++) {
      Label useB = new Label();
      Label store = new Label();
      mv.visitVarInsn(ALOAD, 0);
      mv.visitInsn(ARRAYLENGTH);
      mv.visitJumpInsn(IFNE, useB);
      mv.visitTypeInsn(NEW, aInternal(i));
      mv.visitInsn(DUP);
      mv.visitMethodInsn(INVOKESPECIAL, aInternal(i), "<init>", "()V", false);
      mv.visitFieldInsn(PUTSTATIC, MAIN_INTERNAL, "b" + i, baseDescriptor(i));
      mv.visitJumpInsn(GOTO, store);
      mv.visitLabel(useB);
      mv.visitTypeInsn(NEW, bInternal(i));
      mv.visitInsn(DUP);
      mv.visitMethodInsn(INVOKESPECIAL, bInternal(i), "<init>", "()V", false);
      mv.visitFieldInsn(PUTSTATIC, MAIN_INTERNAL, "b" + i, baseDescriptor(i));
      mv.visitLabel(store);
    }
    mv.visitInsn(ICONST_0);
    mv.visitVarInsn(ISTORE, 1);
    for (int i = 0; i < NUM_HIERARCHIES; i++) {
      for (int m = 0; m < METHODS_PER_HIERARCHY; m++) {
        mv.visitVarInsn(ILOAD, 1);
        mv.visitFieldInsn(GETSTATIC, MAIN_INTERNAL, "b" + i, baseDescriptor(i));
        mv.visitVarInsn(ALOAD, 0);
        mv.visitInsn(ARRAYLENGTH);
        mv.visitMethodInsn(INVOKEVIRTUAL, baseInternal(i), "m" + m, "(I)I", false);
        mv.visitInsn(IADD);
        mv.visitVarInsn(ISTORE, 1);
      }
    }
    mv.visitFieldInsn(GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
    mv.visitVarInsn(ILOAD, 1);
    mv.visitMethodInsn(INVOKEVIRTUAL, "java/io/PrintStream", "println", "(I)V", false);
    mv.visitInsn(RETURN);
    mv.visitMaxs(0, 0);
    mv.visitEnd();
    cw.visitEnd();
    return cw.toByteArray();
  }
}
