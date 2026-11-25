// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.enumunboxing;

import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.google.common.base.Suppliers;
import java.util.function.Supplier;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

@RunWith(Parameterized.class)
public class EnumValuesNewArrayFilledUnboxingTest extends EnumUnboxingTestBase implements Opcodes {

  private enum Variant {
    VALUES_HELPER,
    INLINED_MIXED_CLINIT,
    SELF_REFERENTIAL
  }

  private static final Supplier<byte[]> HELPER_ENUM_DATA =
      Suppliers.memoize(() -> generateEnumClassData(HelperEnum.class, Variant.VALUES_HELPER));
  private static final Supplier<byte[]> MIXED_CLINIT_ENUM_DATA =
      Suppliers.memoize(
          () -> generateEnumClassData(MixedClinitEnum.class, Variant.INLINED_MIXED_CLINIT));
  private static final Supplier<byte[]> SELF_REFERENTIAL_ENUM_DATA =
      Suppliers.memoize(
          () -> generateEnumClassData(SelfReferentialEnum.class, Variant.SELF_REFERENTIAL));

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void testValuesHelperWithCachedValuesArray() throws Exception {
    testForR8(parameters)
        .addProgramClasses(HelperMain.class)
        .addProgramClassFileData(HELPER_ENUM_DATA.get())
        .addKeepMainRule(HelperMain.class)
        .addKeepRules(
            "-neverinline class " + HelperEnum.class.getTypeName() + " { static *** $values(); }")
        .enableProguardTestOptions()
        .enableInliningAnnotations()
        .addEnumUnboxingInspector(inspector -> inspector.assertNotUnboxed(HelperEnum.class))
        .run(parameters.getRuntime(), HelperMain.class)
        .assertSuccessWithOutputLines("0", "1", "1");
  }

  @Test
  public void testInlinedValuesArrayWithNewInstanceAndStaticGet() throws Exception {
    testForR8(parameters)
        .addProgramClasses(MixedClinitMain.class)
        .addProgramClassFileData(MIXED_CLINIT_ENUM_DATA.get())
        .addKeepMainRule(MixedClinitMain.class)
        .addOptionsModification(options -> options.enableRedundantLoadAndStoreElimination = false)
        .enableInliningAnnotations()
        .addEnumUnboxingInspector(inspector -> inspector.assertNotUnboxed(MixedClinitEnum.class))
        .run(parameters.getRuntime(), MixedClinitMain.class)
        .assertSuccessWithOutputLines("0", "1", "1");
  }

  @Test
  public void testSelfReferentialValuesArrayDoesNotRecurse() throws Exception {
    testForR8(parameters)
        .addProgramClasses(SelfReferentialMain.class)
        .addProgramClassFileData(SELF_REFERENTIAL_ENUM_DATA.get())
        .addKeepMainRule(SelfReferentialMain.class)
        .addOptionsModification(options -> options.enableRedundantLoadAndStoreElimination = false)
        .enableInliningAnnotations()
        .addEnumUnboxingInspector(
            inspector -> inspector.assertNotUnboxed(SelfReferentialEnum.class))
        .run(parameters.getRuntime(), SelfReferentialMain.class)
        .assertSuccessWithOutputLines("0", "0", "2");
  }

  private static byte[] generateEnumClassData(Class<?> enumClass, Variant variant) {
    String internalName = binaryName(enumClass);
    String descriptor = descriptor(enumClass);
    String arrayDescriptor = "[" + descriptor;

    ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
    cw.visit(
        V1_8,
        ACC_PUBLIC | ACC_FINAL | ACC_SUPER | ACC_ENUM,
        internalName,
        "Ljava/lang/Enum<" + descriptor + ">;",
        "java/lang/Enum",
        null);

    cw.visitField(ACC_PUBLIC | ACC_STATIC | ACC_FINAL | ACC_ENUM, "A", descriptor, null, null)
        .visitEnd();
    cw.visitField(ACC_PUBLIC | ACC_STATIC | ACC_FINAL | ACC_ENUM, "B", descriptor, null, null)
        .visitEnd();
    if (variant != Variant.SELF_REFERENTIAL) {
      cw.visitField(ACC_STATIC | ACC_FINAL, "VALUES", arrayDescriptor, null, null).visitEnd();
    }
    cw.visitField(
            ACC_PRIVATE | ACC_STATIC | ACC_FINAL | ACC_SYNTHETIC,
            "$VALUES",
            arrayDescriptor,
            null,
            null)
        .visitEnd();

    // private <init>(String name, int ordinal)
    {
      MethodVisitor mv =
          cw.visitMethod(ACC_PRIVATE, "<init>", "(Ljava/lang/String;I)V", null, null);
      mv.visitCode();
      mv.visitVarInsn(ALOAD, 0);
      mv.visitVarInsn(ALOAD, 1);
      mv.visitVarInsn(ILOAD, 2);
      mv.visitMethodInsn(
          INVOKESPECIAL, "java/lang/Enum", "<init>", "(Ljava/lang/String;I)V", false);
      mv.visitInsn(RETURN);
      mv.visitMaxs(0, 0);
      mv.visitEnd();
    }

    // public static Enum[] values()
    {
      MethodVisitor mv =
          cw.visitMethod(ACC_PUBLIC | ACC_STATIC, "values", "()" + arrayDescriptor, null, null);
      mv.visitCode();
      mv.visitFieldInsn(GETSTATIC, internalName, "$VALUES", arrayDescriptor);
      mv.visitMethodInsn(INVOKEVIRTUAL, arrayDescriptor, "clone", "()Ljava/lang/Object;", false);
      mv.visitTypeInsn(CHECKCAST, arrayDescriptor);
      mv.visitInsn(ARETURN);
      mv.visitMaxs(0, 0);
      mv.visitEnd();
    }

    if (variant == Variant.VALUES_HELPER) {
      // private static synthetic Enum[] $values()
      MethodVisitor mv =
          cw.visitMethod(
              ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC,
              "$values",
              "()" + arrayDescriptor,
              null,
              null);
      mv.visitCode();
      mv.visitInsn(ICONST_2);
      mv.visitTypeInsn(ANEWARRAY, internalName);
      mv.visitInsn(DUP);
      mv.visitInsn(ICONST_0);
      mv.visitFieldInsn(GETSTATIC, internalName, "A", descriptor);
      mv.visitInsn(AASTORE);
      mv.visitInsn(DUP);
      mv.visitInsn(ICONST_1);
      mv.visitFieldInsn(GETSTATIC, internalName, "B", descriptor);
      mv.visitInsn(AASTORE);
      mv.visitInsn(ARETURN);
      mv.visitMaxs(0, 0);
      mv.visitEnd();
    }

    // static <clinit>()
    {
      MethodVisitor mv = cw.visitMethod(ACC_STATIC, "<clinit>", "()V", null, null);
      mv.visitCode();

      // Local 0 = new Enum("A", 0); Enum.A = local 0;
      mv.visitTypeInsn(NEW, internalName);
      mv.visitInsn(DUP);
      mv.visitLdcInsn("A");
      mv.visitInsn(ICONST_0);
      mv.visitMethodInsn(INVOKESPECIAL, internalName, "<init>", "(Ljava/lang/String;I)V", false);
      mv.visitInsn(DUP);
      mv.visitVarInsn(ASTORE, 0);
      mv.visitFieldInsn(PUTSTATIC, internalName, "A", descriptor);

      // Local 1 = new Enum("B", 1); Enum.B = local 1;
      mv.visitTypeInsn(NEW, internalName);
      mv.visitInsn(DUP);
      mv.visitLdcInsn("B");
      mv.visitInsn(ICONST_1);
      mv.visitMethodInsn(INVOKESPECIAL, internalName, "<init>", "(Ljava/lang/String;I)V", false);
      mv.visitInsn(DUP);
      mv.visitVarInsn(ASTORE, 1);
      mv.visitFieldInsn(PUTSTATIC, internalName, "B", descriptor);

      if (variant == Variant.SELF_REFERENTIAL) {
        // $VALUES = new Enum[] { local 0, Enum.A };
        mv.visitInsn(ICONST_2);
        mv.visitTypeInsn(ANEWARRAY, internalName);
        mv.visitInsn(DUP);
        mv.visitInsn(ICONST_0);
        mv.visitVarInsn(ALOAD, 0);
        mv.visitInsn(AASTORE);
        mv.visitInsn(DUP);
        mv.visitInsn(ICONST_1);
        mv.visitFieldInsn(GETSTATIC, internalName, "A", descriptor);
        mv.visitInsn(AASTORE);
        mv.visitFieldInsn(PUTSTATIC, internalName, "$VALUES", arrayDescriptor);
      } else if (variant == Variant.VALUES_HELPER) {
        // $VALUES = $values();
        mv.visitMethodInsn(INVOKESTATIC, internalName, "$values", "()" + arrayDescriptor, false);
        mv.visitFieldInsn(PUTSTATIC, internalName, "$VALUES", arrayDescriptor);

        // VALUES = new Enum[] { Enum.A, Enum.B }; (forwarded to local 0, local 1 by RLSE)
        mv.visitInsn(ICONST_2);
        mv.visitTypeInsn(ANEWARRAY, internalName);
        mv.visitInsn(DUP);
        mv.visitInsn(ICONST_0);
        mv.visitFieldInsn(GETSTATIC, internalName, "A", descriptor);
        mv.visitInsn(AASTORE);
        mv.visitInsn(DUP);
        mv.visitInsn(ICONST_1);
        mv.visitFieldInsn(GETSTATIC, internalName, "B", descriptor);
        mv.visitInsn(AASTORE);
        mv.visitFieldInsn(PUTSTATIC, internalName, "VALUES", arrayDescriptor);
      } else {
        // VALUES = new Enum[] { local 0, local 1 };
        mv.visitInsn(ICONST_2);
        mv.visitTypeInsn(ANEWARRAY, internalName);
        mv.visitInsn(DUP);
        mv.visitInsn(ICONST_0);
        mv.visitVarInsn(ALOAD, 0);
        mv.visitInsn(AASTORE);
        mv.visitInsn(DUP);
        mv.visitInsn(ICONST_1);
        mv.visitVarInsn(ALOAD, 1);
        mv.visitInsn(AASTORE);
        mv.visitFieldInsn(PUTSTATIC, internalName, "VALUES", arrayDescriptor);

        // $VALUES = new Enum[] { Enum.A, Enum.B };
        mv.visitInsn(ICONST_2);
        mv.visitTypeInsn(ANEWARRAY, internalName);
        mv.visitInsn(DUP);
        mv.visitInsn(ICONST_0);
        mv.visitFieldInsn(GETSTATIC, internalName, "A", descriptor);
        mv.visitInsn(AASTORE);
        mv.visitInsn(DUP);
        mv.visitInsn(ICONST_1);
        mv.visitFieldInsn(GETSTATIC, internalName, "B", descriptor);
        mv.visitInsn(AASTORE);
        mv.visitFieldInsn(PUTSTATIC, internalName, "$VALUES", arrayDescriptor);
      }

      mv.visitInsn(RETURN);
      mv.visitMaxs(0, 0);
      mv.visitEnd();
    }

    cw.visitEnd();
    return cw.toByteArray();
  }

  public enum HelperEnum {
    A,
    B;

    static final HelperEnum[] VALUES = new HelperEnum[] {A, B};
  }

  public static class HelperMain {

    @NeverInline
    private static int getOrdinal(HelperEnum e) {
      return e.ordinal();
    }

    public static void main(String[] args) {
      System.out.println(getOrdinal(HelperEnum.A));
      System.out.println(getOrdinal(HelperEnum.VALUES[1]));
      System.out.println(getOrdinal(HelperEnum.values()[1]));
    }
  }

  public enum MixedClinitEnum {
    A,
    B;

    static final MixedClinitEnum[] VALUES = new MixedClinitEnum[] {A, B};
  }

  public static class MixedClinitMain {

    @NeverInline
    private static int getOrdinal(MixedClinitEnum e) {
      return e.ordinal();
    }

    public static void main(String[] args) {
      System.out.println(getOrdinal(MixedClinitEnum.A));
      System.out.println(getOrdinal(MixedClinitEnum.VALUES[1]));
      System.out.println(getOrdinal(MixedClinitEnum.values()[1]));
    }
  }

  public enum SelfReferentialEnum {
    A,
    B
  }

  public static class SelfReferentialMain {

    @NeverInline
    private static int getOrdinal(SelfReferentialEnum e) {
      return e.ordinal();
    }

    public static void main(String[] args) {
      SelfReferentialEnum[] values = SelfReferentialEnum.values();
      System.out.println(getOrdinal(values[0]));
      System.out.println(getOrdinal(values[1]));
      System.out.println(values.length);
    }
  }
}
