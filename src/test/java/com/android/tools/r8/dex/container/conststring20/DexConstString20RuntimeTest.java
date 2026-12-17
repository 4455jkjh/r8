// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.dex.container.conststring20;

import static com.android.tools.r8.DiagnosticsMatcher.diagnosticType;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.R8TestCompileResultBase;
import com.android.tools.r8.TestCompileResult;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.ToolHelper.DexVm;
import com.android.tools.r8.ToolHelper.DexVm.Version;
import com.android.tools.r8.ToolHelper.ProcessResult;
import com.android.tools.r8.dex.Constants;
import com.android.tools.r8.dex.IndexedItemCollection;
import com.android.tools.r8.dex.code.DexConstString20;
import com.android.tools.r8.dex.code.DexInstruction;
import com.android.tools.r8.errors.UnsupportedAndroidApiLevelDiagnostic;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.DexVersion;
import com.android.tools.r8.utils.ZipUtils.ZipBuilder;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.DexInstructionSubject;
import com.android.tools.r8.utils.codeinspector.InstructionSubject;
import com.android.tools.r8.utils.codeinspector.InstructionSubject.JumboStringMode;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.android.tools.r8.utils.internal.ListUtils;
import com.android.tools.r8.utils.internal.StringUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class DexConstString20RuntimeTest extends DexConstString20TestBase {

  // All sentinel strings start with ASCII 0x22..0x26 ('"'..'&'), sorting after '!' (0x21)
  // padding and before all Java/DEX identifiers, descriptors ('(' = 0x28), and '~' (0x7e) markers.
  private static final String AT_FFFF = "\"at_ffff";
  private static final String AT_10000 = "#at_10000";
  private static final String HIGH_NIBBLE_1 = "%high_nibble_1";

  private static final String AT_10FFFF = "\"at_10ffff";
  private static final String AT_110000 = "#at_110000";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters()
        .withDexRuntime(Version.MAIN)
        .withApiLevel(AndroidApiLevel.MAIN)
        .build();
  }

  @Test
  public void testD8WithClasses() throws Exception {
    TestCompileResult<?, ?> compileResult =
        testForD8(parameters)
            .addProgramClasses(BasicMain.class)
            .addProgramClassFileData(get32KClassesWith64KStrings())
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().enableDexConstString20 = true;
                  options.getTestingOptions().forceDexContainerFormat = true;
                })
            .release()
            .compile()
            .inspect(
                inspector ->
                    assertTrue(
                        findConstString(inspector.clazz(BasicMain.class).mainMethod(), "z")
                            .isConstString20()));

    byte[] dex = Files.readAllBytes(compileResult.writeSingleDexOutputToFile());
    validate(dex, DexVersion.V42);
    assertTrue(indexOf(parseStringPool(dex), "z") > Constants.U16BIT_MAX);

    compileResult.run(parameters.getRuntime(), BasicMain.class).assertSuccessWithOutputLines("z");
  }

  @Test
  public void testD8BoundariesAndRegisters() throws Exception {
    String expectedOutput =
        StringUtils.lines(
            AT_FFFF,
            AT_10000,
            HIGH_NIBBLE_1,
            "&r00",
            "&r01",
            "&r02",
            "&r03",
            "&r04",
            "&r05",
            "&r06",
            "&r07",
            "&r08",
            "&r09",
            "&r10",
            "&r11",
            "&r12",
            "&r13",
            "&r14",
            "&r15",
            "&r16");

    TestCompileResult<?, ?> compileResult =
        testForD8(parameters)
            .addProgramClasses(BoundariesAndRegistersMain.class)
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().enableDexConstString20 = true;
                  options.getTestingOptions().forceDexContainerFormat = true;
                  options.getTestingOptions().collectIndexedItemsCallback =
                      DexConstString20RuntimeTest::fillStringPoolBoundariesAndHighNibble;
                })
            .release()
            .compile()
            .inspect(
                inspector -> {
                  ClassSubject mainClass = inspector.clazz(BoundariesAndRegistersMain.class);
                  MethodSubject mainMethod = mainClass.mainMethod();
                  assertConstString16(findConstString(mainMethod, AT_FFFF));
                  assertTrue(findConstString(mainMethod, AT_10000).isConstString20());
                  assertTrue(findConstString(mainMethod, HIGH_NIBBLE_1).isConstString20());

                  MethodSubject manyRegisters = mainClass.uniqueMethodWithOriginalName("manyRegs");
                  Set<Integer> constString20Registers = new HashSet<>();
                  boolean sawJumbo = false;
                  for (DexInstruction instruction :
                      manyRegisters.getMethod().getCode().asDexCode().instructions) {
                    if (instruction.isConstString20()) {
                      DexConstString20 insn = instruction.asConstString20();
                      constString20Registers.add((int) insn.A);
                    } else if (instruction.isConstStringJumbo()) {
                      sawJumbo = true;
                    }
                  }
                  assertTrue(constString20Registers.contains(0));
                  assertTrue(constString20Registers.contains(15));
                  assertTrue(sawJumbo);
                });

    byte[] dex = Files.readAllBytes(compileResult.writeSingleDexOutputToFile());
    validate(dex, DexVersion.V42);
    List<DexString> strings = parseStringPool(dex);
    assertEquals(Constants.U16BIT_MAX, indexOf(strings, AT_FFFF));
    assertEquals(DexConstString20.MIN_REFERENCE_INCLUSIVE, indexOf(strings, AT_10000));
    assertEquals(0x20001, indexOf(strings, HIGH_NIBBLE_1));

    Path zip = compileResult.writeToZip();
    assertArtOutput(zip, BoundariesAndRegistersMain.class.getTypeName(), expectedOutput);
    assertArtOutput(
        zip, BoundariesAndRegistersMain.class.getTypeName(), expectedOutput, "--no-compile");
    assertArtOutput(
        zip,
        BoundariesAndRegistersMain.class.getTypeName(),
        expectedOutput,
        "--no-compile",
        "-Xint");
  }

  @Test
  public void testD8MaxIndexAndJumbo() throws Exception {
    String expectedOutput = StringUtils.lines(AT_10FFFF, AT_110000);
    TestCompileResult<?, ?> compileResult =
        testForD8(parameters)
            .addProgramClasses(MaxIndexMain.class)
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().enableDexConstString20 = true;
                  options.getTestingOptions().forceDexContainerFormat = true;
                  options.getTestingOptions().collectIndexedItemsCallback =
                      DexConstString20RuntimeTest::fillStringPoolMaxIndex;
                })
            .release()
            .compile()
            .inspect(
                inspector -> {
                  MethodSubject mainMethod = inspector.clazz(MaxIndexMain.class).mainMethod();
                  assertTrue(findConstString(mainMethod, AT_10FFFF).isConstString20());
                  assertTrue(findConstString(mainMethod, AT_110000).isJumboString());
                });

    byte[] dex = Files.readAllBytes(compileResult.writeSingleDexOutputToFile());
    validate(dex, DexVersion.V42);
    List<DexString> strings = parseStringPool(dex);
    assertEquals(DexConstString20.MAX_REFERENCE_INCLUSIVE, indexOf(strings, AT_10FFFF));
    assertEquals(DexConstString20.MAX_REFERENCE_INCLUSIVE + 1, indexOf(strings, AT_110000));

    Path zip = compileResult.writeToZip();
    assertArtOutput(zip, MaxIndexMain.class.getTypeName(), expectedOutput);
    assertArtOutput(zip, MaxIndexMain.class.getTypeName(), expectedOutput, "--no-compile", "-Xint");
  }

  @Test
  public void testR8() throws Exception {
    R8TestCompileResultBase<?> compileResult =
        testForR8(parameters)
            .addProgramClasses(R8Main.class)
            .addKeepMainRule(R8Main.class)
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().enableDexConstString20 = true;
                  options.getTestingOptions().forceDexContainerFormat = true;
                  options.getTestingOptions().collectIndexedItemsCallback =
                      DexConstString20RuntimeTest::fillStringPoolBoundariesAndHighNibble;
                })
            .allowDiagnosticWarningMessages()
            .compileWithExpectedDiagnostics(
                diagnostics ->
                    diagnostics
                        .assertOnlyWarnings()
                        .assertWarningsMatch(
                            diagnosticType(UnsupportedAndroidApiLevelDiagnostic.class)))
            .inspect(
                inspector -> {
                  MethodSubject mainMethod = inspector.clazz(R8Main.class).mainMethod();
                  assertConstString16(findConstString(mainMethod, AT_FFFF));
                  assertTrue(findConstString(mainMethod, AT_10000).isConstString20());
                  assertTrue(findConstString(mainMethod, HIGH_NIBBLE_1).isConstString20());
                });

    byte[] dex = Files.readAllBytes(compileResult.writeSingleDexOutputToFile());
    validate(dex, DexVersion.V42);
    compileResult
        .run(parameters.getRuntime(), R8Main.class)
        .assertSuccessWithOutputLines(AT_FFFF, AT_10000, HIGH_NIBBLE_1);
  }

  @Test
  public void testD8Merge() throws Exception {
    byte[] inputDex =
        Files.readAllBytes(
            testForD8(parameters)
                .addProgramClasses(BasicMain.class)
                .addOptionsModification(
                    options -> {
                      options.getTestingOptions().enableDexConstString20 = true;
                      options.getTestingOptions().forceDexContainerFormat = true;
                      options.getTestingOptions().collectIndexedItemsCallback =
                          DexConstString20RuntimeTest::fillStringPoolBoundariesAndHighNibble;
                    })
                .release()
                .compile()
                .inspect(
                    inspector ->
                        assertTrue(
                            findConstString(inspector.clazz(BasicMain.class).mainMethod(), "z")
                                .isConstString20()))
                .writeSingleDexOutputToFile());
    validate(inputDex, DexVersion.V42);

    TestCompileResult<?, ?> merged =
        testForD8(parameters)
            .addProgramDexFileData(inputDex)
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().enableDexConstString20 = true;
                  options.getTestingOptions().forceDexContainerFormat = true;
                  options.getTestingOptions().collectIndexedItemsCallback =
                      DexConstString20RuntimeTest::fillStringPoolBoundariesAndHighNibble;
                })
            .release()
            .compile()
            .inspect(
                inspector ->
                    assertTrue(
                        findConstString(inspector.clazz(BasicMain.class).mainMethod(), "z")
                            .isConstString20()));

    byte[] mergedDex = Files.readAllBytes(merged.writeSingleDexOutputToFile());
    validate(mergedDex, DexVersion.V42);
    merged.run(parameters.getRuntime(), BasicMain.class).assertSuccessWithOutputLines("z");
  }

  @Test
  public void testRejectedInDex041() throws Exception {
    byte[] dex =
        Files.readAllBytes(
            testForD8(parameters)
                .addProgramClasses(BasicMain.class)
                .addOptionsModification(
                    options -> {
                      options.getTestingOptions().enableDexConstString20 = true;
                      options.getTestingOptions().forceDexContainerFormat = true;
                      options.getTestingOptions().collectIndexedItemsCallback =
                          DexConstString20RuntimeTest::fillStringPoolBoundariesAndHighNibble;
                    })
                .release()
                .compile()
                .inspect(
                    inspector ->
                        assertTrue(
                            findConstString(inspector.clazz(BasicMain.class).mainMethod(), "z")
                                .isConstString20()))
                .writeSingleDexOutputToFile());
    assertEquals('0', dex[4]);
    assertEquals('4', dex[5]);
    assertEquals('2', dex[6]);
    // Byte 6 is inside the magic header (bytes 0..7), outside the Adler32 checksum and SHA-1.
    dex[6] = '1';

    Path dex041Zip = temp.newFolder().toPath().resolve("dex041.zip");
    ZipBuilder.builder(dex041Zip).addBytes("classes.dex", dex).build();

    ProcessResult result =
        ToolHelper.runArtRaw(
            Collections.singletonList(dex041Zip.toString()),
            BasicMain.class.getTypeName(),
            builder -> builder.appendArtOption("--no-compile"),
            parameters.getRuntime().asDex().getVm(),
            false);
    assertNotEquals(0, result.exitCode);
    assertThat(result.stderr, containsString("VerifyError"));
  }

  private void assertArtOutput(
      Path zip, String mainClass, String expectedOutput, String... artOptions) throws IOException {
    DexVm vm = parameters.getRuntime().asDex().getVm();
    ProcessResult result =
        ToolHelper.runArtNoVerificationErrorsRaw(
            Collections.singletonList(zip.toString()),
            mainClass,
            builder -> {
              for (String option : artOptions) {
                builder.appendArtOption(option);
              }
            },
            vm);
    assertEquals(expectedOutput, result.stdout);
  }

  private static void fillStringPoolBoundariesAndHighNibble(
      AppView<?> appView, DexProgramClass clazz, IndexedItemCollection indexedItemCollection) {
    for (int i = 0; i < Constants.U16BIT_SIZE - 1; i++) {
      indexedItemCollection.addString(appView.dexItemFactory().createString("!" + i));
    }
    for (int i = 0; i < Constants.U16BIT_SIZE; i++) {
      indexedItemCollection.addString(appView.dexItemFactory().createString("$" + i));
    }
  }

  private static void fillStringPoolMaxIndex(
      AppView<?> appView, DexProgramClass clazz, IndexedItemCollection indexedItemCollection) {
    for (int i = 0; i < DexConstString20.MAX_REFERENCE_INCLUSIVE; i++) {
      indexedItemCollection.addString(appView.dexItemFactory().createString("!" + i));
    }
  }

  private static DexInstructionSubject findConstString(MethodSubject method, String value) {
    return method
        .streamInstructions()
        .filter(i -> i.isConstString(value, JumboStringMode.ALLOW))
        .map(InstructionSubject::asDexInstruction)
        .findFirst()
        .orElseThrow(() -> new AssertionError("Missing const-string: " + value));
  }

  private static void assertConstString16(DexInstructionSubject instruction) {
    assertTrue(instruction.isConstString());
    assertFalse(instruction.isConstString20());
    assertFalse(instruction.isJumboString());
  }

  private static int indexOf(List<DexString> strings, String value) {
    return ListUtils.firstIndexMatching(strings, s -> s.isEqualTo(value));
  }

  static class BasicMain {

    public static void main(String[] args) {
      System.out.println("z");
    }
  }

  static class R8Main {

    public static void main(String[] args) {
      System.out.println(AT_FFFF);
      System.out.println(AT_10000);
      System.out.println(HIGH_NIBBLE_1);
    }
  }

  static class MaxIndexMain {

    public static void main(String[] args) {
      System.out.println(AT_10FFFF);
      System.out.println(AT_110000);
    }
  }

  static class BoundariesAndRegistersMain {

    public static void main(String[] args) {
      System.out.println(AT_FFFF);
      System.out.println(AT_10000);
      System.out.println(HIGH_NIBBLE_1);
      manyRegs();
    }

    static void manyRegs() {
      print17(
          "&r00", "&r01", "&r02", "&r03", "&r04", "&r05", "&r06", "&r07", "&r08", "&r09", "&r10",
          "&r11", "&r12", "&r13", "&r14", "&r15", "&r16");
    }

    static void print17(
        String s0,
        String s1,
        String s2,
        String s3,
        String s4,
        String s5,
        String s6,
        String s7,
        String s8,
        String s9,
        String s10,
        String s11,
        String s12,
        String s13,
        String s14,
        String s15,
        String s16) {
      System.out.println(s0);
      System.out.println(s1);
      System.out.println(s2);
      System.out.println(s3);
      System.out.println(s4);
      System.out.println(s5);
      System.out.println(s6);
      System.out.println(s7);
      System.out.println(s8);
      System.out.println(s9);
      System.out.println(s10);
      System.out.println(s11);
      System.out.println(s12);
      System.out.println(s13);
      System.out.println(s14);
      System.out.println(s15);
      System.out.println(s16);
    }
  }
}
