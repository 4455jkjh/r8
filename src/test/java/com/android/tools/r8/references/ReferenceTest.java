// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.references;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.google.common.collect.ImmutableList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class ReferenceTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public ReferenceTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  private static String repeatChar(char c, int count) {
    StringBuilder sb = new StringBuilder(count);
    for (int i = 0; i < count; i++) {
      sb.append(c);
    }
    return sb.toString();
  }

  @Test
  public void testMethodFromSmaliDescriptorValid() {
    String zeroArgVoid = "Lfoo/bar/Baz;->m()V";
    MethodReference zeroArgVoidRef = Reference.methodFromSmaliDescriptor(zeroArgVoid);
    assertEquals(Reference.methodFromDescriptor("Lfoo/bar/Baz;", "m", "()V"), zeroArgVoidRef);
    assertEquals(zeroArgVoid, zeroArgVoidRef.toSmaliDescriptor());

    String defaultPkg = "La;->b(I)V";
    MethodReference defaultPkgRef = Reference.methodFromSmaliDescriptor(defaultPkg);
    assertEquals(
        Reference.method(
            Reference.classFromDescriptor("La;"), "b", ImmutableList.of(Reference.INT), null),
        defaultPkgRef);
    assertEquals(defaultPkg, defaultPkgRef.toSmaliDescriptor());

    String allPrimitives = "Lfoo/Bar;->prim(ZBCSIFJD)Z";
    MethodReference allPrimitivesRef = Reference.methodFromSmaliDescriptor(allPrimitives);
    assertEquals(
        Reference.method(
            Reference.classFromDescriptor("Lfoo/Bar;"),
            "prim",
            ImmutableList.of(
                Reference.BOOL,
                Reference.BYTE,
                Reference.CHAR,
                Reference.SHORT,
                Reference.INT,
                Reference.FLOAT,
                Reference.LONG,
                Reference.DOUBLE),
            Reference.BOOL),
        allPrimitivesRef);
    assertEquals(allPrimitives, allPrimitivesRef.toSmaliDescriptor());

    List<String> primitiveReturnDescriptors =
        ImmutableList.of("Z", "B", "C", "S", "I", "F", "J", "D");
    for (String ret : primitiveReturnDescriptors) {
      String smali = "La;->m()" + ret;
      MethodReference ref = Reference.methodFromSmaliDescriptor(smali);
      assertEquals(Reference.methodFromDescriptor("La;", "m", "()" + ret), ref);
      assertEquals(smali, ref.toSmaliDescriptor());
    }

    String complexTypes = "Lfoo/Bar;->calc(Ljava/lang/String;[I[[La/b/C;)Ljava/lang/Object;";
    MethodReference complexRef = Reference.methodFromSmaliDescriptor(complexTypes);
    assertEquals(
        Reference.method(
            Reference.classFromDescriptor("Lfoo/Bar;"),
            "calc",
            ImmutableList.of(
                Reference.classFromDescriptor("Ljava/lang/String;"),
                Reference.array(Reference.INT, 1),
                Reference.array(Reference.classFromDescriptor("La/b/C;"), 2)),
            Reference.classFromDescriptor("Ljava/lang/Object;")),
        complexRef);
    assertEquals(complexTypes, complexRef.toSmaliDescriptor());

    String maxDimArrays = "La;->arr(" + repeatChar('[', 255) + "I)" + repeatChar('[', 255) + "La;";
    MethodReference maxDimRef = Reference.methodFromSmaliDescriptor(maxDimArrays);
    assertEquals(
        Reference.method(
            Reference.classFromDescriptor("La;"),
            "arr",
            ImmutableList.of(Reference.array(Reference.INT, 255)),
            Reference.array(Reference.classFromDescriptor("La;"), 255)),
        maxDimRef);
    assertEquals(maxDimArrays, maxDimRef.toSmaliDescriptor());

    String initMethod = "Lfoo/Bar;-><init>(I)V";
    MethodReference initRef = Reference.methodFromSmaliDescriptor(initMethod);
    assertEquals(
        Reference.method(
            Reference.classFromDescriptor("Lfoo/Bar;"),
            "<init>",
            ImmutableList.of(Reference.INT),
            null),
        initRef);
    assertEquals(initMethod, initRef.toSmaliDescriptor());

    String clinitMethod = "Lfoo/Bar;-><clinit>()V";
    MethodReference clinitRef = Reference.methodFromSmaliDescriptor(clinitMethod);
    assertEquals(Reference.classConstructor(Reference.classFromDescriptor("Lfoo/Bar;")), clinitRef);
    assertEquals(clinitMethod, clinitRef.toSmaliDescriptor());

    List<String> specialValidNames =
        ImmutableList.of(
            "La;->foo$bar_1-2()V", "La;->foo bar()V", "Lf\u00e9/B\u00e4r;->m\u00e9()V");
    for (String smali : specialValidNames) {
      assertEquals(smali, Reference.methodFromSmaliDescriptor(smali).toSmaliDescriptor());
    }
  }

  @Test
  public void testMethodFromSmaliDescriptorInvalid() {
    assertThrows(NullPointerException.class, () -> Reference.methodFromSmaliDescriptor(null));

    List<String> invalidDescriptors =
        ImmutableList.of(
            // Trailing suffixes / inline caches / whitespace
            "Lfoo/bar/Baz;->m()V+LAClass;",
            "La;->b()I+Lc;",
            "La;->b()La;+Lc;",
            "La;->b()[I+Lc;",
            "La;->b()[La;+Lc;",
            "La;->b()La;extra",
            "La;->b()V ",
            " La;->b()V",
            "La; ->m()V",
            // Missing/malformed delimiters and parens
            "",
            "Lfoo/bar/Baz;",
            "Lfoo/bar/Baz;->",
            "->m()V",
            "Lfoo/bar/Baz;->()V",
            "Lfoo/bar/Baz;->m",
            "Lfoo/bar/Baz;->m()",
            "Lfoo/bar/Baz;->m(I",
            "Lfoo/bar/Baz;->m(I)",
            "Lfoo/bar/Baz;->m((I)V",
            "Lfoo/bar/Baz;->m(I))V",
            "Lfoo/bar/Baz;->m(I)V)V",
            // Invalid holders
            "L;->m()V",
            "La->m()V",
            "a;->m()V",
            "La.b;->m()V",
            "L/a;->m()V",
            "La/;->m()V",
            "La//b;->m()V",
            "[La;->m()V",
            "I->m()V",
            "La;b;->m()V",
            "Lfoo/Bar*;->m()V",
            "Lfoo/Bar?;->m()V",
            // Invalid method names
            "La;->foo?()V",
            "La;->*()V",
            "La;->a.b()V",
            "La;->a/b()V",
            "La;->a;b()V",
            "La;->a->b()V",
            "La;-><foo>()V",
            "La;-><>()V",
            "La;-><init()V",
            // Invalid parameter and return types
            "La;->m(V)V",
            "La;->m([V)V",
            "La;->m([)V",
            "La;->m([[)V",
            "La;->m(X)V",
            "La;->m([X)V",
            "La;->m(L;)V",
            "La;->m(La.b;)V",
            "La;->m(L/a;)V",
            "La;->m(La/;)V",
            "La;->m(La//b;)V",
            "La;->m(La)V",
            "La;->m(La)Lb;",
            "La;->m(Lfoo/Bar*;)V",
            "La;->m()X",
            "La;->m()[V",
            "La;->m()[",
            "La;->m()L;",
            "La;->m()La",
            "La;->m()La.b;",
            "La;->m()La//b;",
            "La;->m()Lfoo/Bar?;",
            "La;->m(" + repeatChar('[', 256) + "I)V",
            "La;->m()" + repeatChar('[', 256) + "I");

    for (String invalid : invalidDescriptors) {
      assertThrows(
          "Expected IllegalArgumentException for: " + invalid,
          IllegalArgumentException.class,
          () -> Reference.methodFromSmaliDescriptor(invalid));
    }
  }

  @Test
  public void testFieldFromSmaliDescriptorValid() {
    List<String> primitiveDescriptors = ImmutableList.of("Z", "B", "C", "S", "I", "F", "J", "D");
    for (String prim : primitiveDescriptors) {
      String smali = "Lfoo/bar/Baz;->f:" + prim;
      FieldReference ref = Reference.fieldFromSmaliDescriptor(smali);
      assertEquals(
          Reference.field(
              Reference.classFromDescriptor("Lfoo/bar/Baz;"),
              "f",
              Reference.primitiveFromDescriptor(prim)),
          ref);
      assertEquals(smali, ref.toSmaliDescriptor());
    }

    String defaultPkgClassField = "La;->f:Ljava/lang/String;";
    FieldReference classFieldRef = Reference.fieldFromSmaliDescriptor(defaultPkgClassField);
    assertEquals(
        Reference.field(
            Reference.classFromDescriptor("La;"),
            "f",
            Reference.classFromDescriptor("Ljava/lang/String;")),
        classFieldRef);
    assertEquals(defaultPkgClassField, classFieldRef.toSmaliDescriptor());

    String arrayField = "Lfoo/Bar;->arr:[[Ljava/lang/Object;";
    FieldReference arrayFieldRef = Reference.fieldFromSmaliDescriptor(arrayField);
    assertEquals(
        Reference.field(
            Reference.classFromDescriptor("Lfoo/Bar;"),
            "arr",
            Reference.array(Reference.classFromDescriptor("Ljava/lang/Object;"), 2)),
        arrayFieldRef);
    assertEquals(arrayField, arrayFieldRef.toSmaliDescriptor());

    String maxDimField = "La;->arr:" + repeatChar('[', 255) + "I";
    FieldReference maxDimFieldRef = Reference.fieldFromSmaliDescriptor(maxDimField);
    assertEquals(
        Reference.field(
            Reference.classFromDescriptor("La;"), "arr", Reference.array(Reference.INT, 255)),
        maxDimFieldRef);
    assertEquals(maxDimField, maxDimFieldRef.toSmaliDescriptor());

    List<String> specialValidFields = ImmutableList.of("La;->foo$bar_1-2:I", "La;-><custom>:I");
    for (String smali : specialValidFields) {
      assertEquals(smali, Reference.fieldFromSmaliDescriptor(smali).toSmaliDescriptor());
    }
  }

  @Test
  public void testFieldFromSmaliDescriptorInvalid() {
    assertThrows(NullPointerException.class, () -> Reference.fieldFromSmaliDescriptor(null));

    List<String> invalidDescriptors =
        ImmutableList.of(
            // Trailing suffixes / whitespace
            "Lfoo/bar/Baz;->f:I+LAClass;",
            "La;->f:La;+Lc;",
            "La;->f:[I+Lc;",
            "La;->f:I ",
            " La;->f:I",
            "La; ->f:I",
            // Void and invalid field types
            "La;->f:V",
            "La;->f:[V",
            "La;->f:[",
            "La;->f:X",
            "La;->f:L;",
            "La;->f:La",
            "La;->f:La.b;",
            "La;->f:La//b;",
            "La;->f:I:J",
            "La;->f:" + repeatChar('[', 256) + "I",
            // Missing parts
            "",
            "La;",
            "La;->",
            "->f:I",
            "La;->:I",
            "La;->f",
            "La;->f:",
            "La;->m()V",
            // Invalid holders
            "L;->f:I",
            "La->f:I",
            "a;->f:I",
            "La.b;->f:I",
            "L/a;->f:I",
            "La/;->f:I",
            "La//b;->f:I",
            "[La;->f:I",
            // Invalid field names
            "La;->a.b:I",
            "La;->a/b:I",
            "La;->a;b:I",
            "La;->f?:I",
            "La;-><>:I",
            "La;-><f:I",
            "La;->f>:I");

    for (String invalid : invalidDescriptors) {
      assertThrows(
          "Expected IllegalArgumentException for: " + invalid,
          IllegalArgumentException.class,
          () -> Reference.fieldFromSmaliDescriptor(invalid));
    }
  }
}
