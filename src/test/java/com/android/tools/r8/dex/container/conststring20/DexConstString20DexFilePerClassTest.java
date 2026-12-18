// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.dex.container.conststring20;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.D8TestCompileResult;
import com.android.tools.r8.OutputMode;
import com.android.tools.r8.ProgramResource;
import com.android.tools.r8.TestDiagnosticMessages;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.dex.Constants;
import com.android.tools.r8.dex.IndexedItemCollection;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.DexVersion;
import com.android.tools.r8.utils.codeinspector.DexInstructionSubject;
import com.android.tools.r8.utils.codeinspector.InstructionSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.android.tools.r8.utils.internal.ListUtils;
import com.google.common.collect.ImmutableList;
import com.google.common.io.ByteStreams;
import com.google.common.io.Closer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

@RunWith(Parameterized.class)
public class DexConstString20DexFilePerClassTest extends DexConstString20TestBase {

  private static final int HELPER_CLASS_COUNT = 16;
  private static final int FIELDS_PER_HELPER_CLASS = 4500;
  private static List<byte[]> helperClasses;

  @Parameter(0)
  public TestParameters parameters;

  @Parameter(1)
  public OutputMode outputMode;

  @Parameters(name = "{0}, outputMode = {1}")
  public static List<Object[]> data() {
    return buildParameters(
        getTestParameters().withNoneRuntime().build(),
        ImmutableList.of(OutputMode.DexFilePerClassFile, OutputMode.DexFilePerClass));
  }

  @BeforeClass
  public static void generateHelperClasses() {
    helperClasses = new ArrayList<>(HELPER_CLASS_COUNT);
    for (int c = 0; c < HELPER_CLASS_COUNT; c++) {
      ClassWriter cw = new ClassWriter(0);
      cw.visit(
          Opcodes.V1_8,
          Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
          "Helper" + c,
          null,
          "java/lang/Object",
          null);
      for (int f = 0; f < FIELDS_PER_HELPER_CLASS; f++) {
        cw.visitField(Opcodes.ACC_PUBLIC, "a" + c + "_" + f, "I", null, null).visitEnd();
      }
      cw.visitEnd();
      helperClasses.add(cw.toByteArray());
    }
  }

  @Test
  public void testMultipleClassesCombinedStringsNotShared() throws Exception {
    D8TestCompileResult compileResult =
        testForD8(Backend.DEX)
            .addInnerClasses(getClass())
            .addProgramClassFileData(helperClasses)
            .setMinApi(AndroidApiLevel.ANDROID_18)
            .setOutputMode(outputMode)
            .release()
            .compileWithExpectedDiagnostics(TestDiagnosticMessages::assertNoMessages)
            .inspect(
                inspector -> {
                  MethodSubject mainMethod = inspector.clazz(Main.class).mainMethod();
                  List<DexInstructionSubject> constStrings =
                      mainMethod
                          .streamInstructions()
                          .filter(InstructionSubject::isConstString)
                          .map(InstructionSubject::asDexInstruction)
                          .collect(Collectors.toList());
                  assertEquals(1, constStrings.size());
                  DexInstructionSubject constString = constStrings.get(0);
                  assertTrue(constString.isConstString());
                  assertFalse(constString.isConstString20());
                  assertFalse(constString.isJumboString());
                });

    validateDex(compileResult.writeToZip(), 1 + HELPER_CLASS_COUNT, DexVersion.V39);

    List<DexString> strings = parseStringPool(getDexBytesForClass(compileResult, Main.class));
    assertTrue(strings.size() < 100);
    assertTrue(strings.stream().noneMatch(s -> s.isEqualTo("a0_0")));
    int zIndex = ListUtils.firstIndexMatching(strings, s -> s.isEqualTo("z"));
    assertTrue(zIndex >= 0 && zIndex < Constants.U16BIT_SIZE);
  }

  @Test
  public void testSingleClassOver64KStringsUsesJumbo() throws Exception {
    D8TestCompileResult compileResult =
        testForD8(Backend.DEX)
            .addInnerClasses(getClass())
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().collectIndexedItemsCallback =
                      DexConstString20DexFilePerClassTest::fillStringPool64K;
                })
            .setMinApi(AndroidApiLevel.ANDROID_18)
            .setOutputMode(outputMode)
            .release()
            .compileWithExpectedDiagnostics(TestDiagnosticMessages::assertNoMessages)
            .inspect(
                inspector -> {
                  MethodSubject mainMethod = inspector.clazz(Main.class).mainMethod();
                  List<DexInstructionSubject> constStrings =
                      mainMethod
                          .streamInstructions()
                          .filter(InstructionSubject::isConstString)
                          .map(InstructionSubject::asDexInstruction)
                          .collect(Collectors.toList());
                  assertEquals(1, constStrings.size());
                  DexInstructionSubject constString = constStrings.get(0);
                  assertTrue(constString.isJumboString());
                  assertFalse(constString.isConstString20());
                });

    validateDex(compileResult.writeToZip(), 1, DexVersion.V39);

    List<DexString> strings = parseStringPool(getDexBytesForClass(compileResult, Main.class));
    int zIndex = ListUtils.firstIndexMatching(strings, s -> s.isEqualTo("z"));
    assertTrue(zIndex > Constants.U16BIT_MAX);
  }

  @Test
  public void testConstString20InputRewrittenToJumbo() throws Exception {
    Path v42DexPath =
        testForD8(Backend.DEX)
            .addInnerClasses(getClass())
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().collectIndexedItemsCallback =
                      DexConstString20DexFilePerClassTest::fillStringPool64K;
                })
            .setMinApi(AndroidApiLevel.ANDROID_18)
            .release()
            .compileWithExpectedDiagnostics(TestDiagnosticMessages::assertNoMessages)
            .inspect(
                inspector -> {
                  MethodSubject mainMethod = inspector.clazz(Main.class).mainMethod();
                  assertTrue(
                      mainMethod
                          .streamInstructions()
                          .anyMatch(InstructionSubject::isConstString20));
                })
            .writeSingleDexOutputToFile();
    byte[] v42Dex = Files.readAllBytes(v42DexPath);
    validate(v42Dex, DexVersion.V42);

    D8TestCompileResult compileResult =
        testForD8(Backend.DEX)
            .addProgramDexFileData(v42Dex)
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().collectIndexedItemsCallback =
                      DexConstString20DexFilePerClassTest::fillStringPool64K;
                })
            .setMinApi(AndroidApiLevel.ANDROID_18)
            .setOutputMode(outputMode)
            .release()
            .compileWithExpectedDiagnostics(TestDiagnosticMessages::assertNoMessages)
            .inspect(
                inspector -> {
                  MethodSubject mainMethod = inspector.clazz(Main.class).mainMethod();
                  List<DexInstructionSubject> constStrings =
                      mainMethod
                          .streamInstructions()
                          .filter(InstructionSubject::isConstString)
                          .map(InstructionSubject::asDexInstruction)
                          .collect(Collectors.toList());
                  assertEquals(1, constStrings.size());
                  DexInstructionSubject constString = constStrings.get(0);
                  assertTrue(constString.isJumboString());
                  assertFalse(constString.isConstString20());
                });

    validateDex(compileResult.writeToZip(), 1, DexVersion.V39);

    List<DexString> strings = parseStringPool(getDexBytesForClass(compileResult, Main.class));
    int zIndex = ListUtils.firstIndexMatching(strings, s -> s.isEqualTo("z"));
    assertTrue(zIndex > Constants.U16BIT_MAX);
  }

  private byte[] getDexBytesForClass(D8TestCompileResult compileResult, Class<?> clazz)
      throws Exception {
    try (Closer closer = Closer.create()) {
      for (ProgramResource dex : compileResult.getApp().getDexProgramResourcesForTesting()) {
        if (dex.getClassDescriptors().contains(descriptor(clazz))) {
          return ByteStreams.toByteArray(closer.register(dex.getByteStream()));
        }
      }
    }
    throw new AssertionError("Missing DEX resource for " + clazz.getTypeName());
  }

  private static void fillStringPool64K(
      AppView<?> appView, DexProgramClass clazz, IndexedItemCollection indexedItemCollection) {
    assertEquals(Main.class.getTypeName(), clazz.getTypeName());
    for (int i = 0; i < Constants.U16BIT_SIZE; i++) {
      indexedItemCollection.addString(appView.dexItemFactory().createString("A" + i));
    }
  }

  static class Main {

    public static void main(String[] args) {
      System.out.println("z");
    }
  }
}
