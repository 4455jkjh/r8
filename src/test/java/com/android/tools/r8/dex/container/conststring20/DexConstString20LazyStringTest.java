// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.dex.container.conststring20;

import static com.android.tools.r8.DiagnosticsMatcher.diagnosticType;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.StringConsumer;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.dex.Constants;
import com.android.tools.r8.dex.IndexedItemCollection;
import com.android.tools.r8.errors.UnsupportedAndroidApiLevelDiagnostic;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.DexVersion;
import com.android.tools.r8.utils.codeinspector.DexInstructionSubject;
import com.android.tools.r8.utils.codeinspector.InstructionSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.android.tools.r8.utils.internal.ListUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class DexConstString20LazyStringTest extends DexConstString20TestBase {

  private static final String S_65534 = "$s65534";
  private static final String S_65535 = "$s65535";
  private static final String S_65536 = "$s65536";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  @Test
  public void testLazyStringsSortingAfterBoundary() throws Exception {
    // Both lazy strings (source file "~source-..." and marker "~~R8{...}") sort after S_65536,
    // so S_65534 and S_65535 stay below 2^16 despite being in the [2^16 - 2, 2^16 - 1] window.
    byte[] dex = compileWithLazySourceFile("~source-");
    validate(dex, DexVersion.V42);

    List<DexString> strings = parseStringPool(dex);
    assertEquals(Constants.U16BIT_SIZE - 2, indexOf(strings, S_65534));
    assertEquals(Constants.U16BIT_SIZE - 1, indexOf(strings, S_65535));
    assertEquals(Constants.U16BIT_SIZE, indexOf(strings, S_65536));
  }

  @Test
  public void testOneLazyStringSortingBeforeBoundary() throws Exception {
    // Source file "!source-..." sorts before all '#' filler strings, shifting S_65534 -> 65535
    // (still const-string) and S_65535 -> 65536 (const-string/20).
    byte[] dex = compileWithLazySourceFile("!source-");
    validate(dex, DexVersion.V42);

    List<DexString> strings = parseStringPool(dex);
    assertEquals(Constants.U16BIT_SIZE - 1, indexOf(strings, S_65534));
    assertEquals(Constants.U16BIT_SIZE, indexOf(strings, S_65535));
    assertEquals(Constants.U16BIT_SIZE + 1, indexOf(strings, S_65536));
  }

  @Test
  public void testConstString20InputStayingBelowBoundary() throws Exception {
    // Start from a DEX v42 file where S_65535 is already encoded as const-string/20.
    byte[] inputDex = compileWithLazySourceFile("!source-");
    Path output =
        testForD8(Backend.DEX)
            .addProgramDexFileData(inputDex)
            .apply(b -> b.getBuilder().setProguardMapConsumer(StringConsumer.emptyConsumer()))
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().enableDexConstString20 = true;
                  options.getTestingOptions().forceDexContainerFormat = true;
                  options.getTestingOptions().collectIndexedItemsCallback =
                      DexConstString20LazyStringTest::fillStringPoolBeforeBoundary;
                  options.sourceFileProvider = environment -> "~source-" + environment.getMapId();
                })
            .release()
            .setMinApi(AndroidApiLevel.MAIN)
            .compile()
            .inspect(
                inspector -> {
                  MethodSubject mainMethod = inspector.clazz(Main.class).mainMethod();
                  assertConstString16(findConstString(mainMethod, S_65534));
                  assertConstString16(findConstString(mainMethod, S_65535));
                  assertTrue(findConstString(mainMethod, S_65536).isConstString20());
                })
            .writeSingleDexOutputToFile();

    byte[] mergedDex = Files.readAllBytes(output);
    validate(mergedDex, DexVersion.V42);

    List<DexString> strings = parseStringPool(mergedDex);
    assertEquals(Constants.U16BIT_SIZE - 2, indexOf(strings, S_65534));
    assertEquals(Constants.U16BIT_SIZE - 1, indexOf(strings, S_65535));
    assertEquals(Constants.U16BIT_SIZE, indexOf(strings, S_65536));
  }

  private byte[] compileWithLazySourceFile(String sourceFilePrefix) throws Exception {
    boolean shiftsByOne = sourceFilePrefix.startsWith("!");
    Path output =
        testForR8(Backend.DEX)
            .addInnerClasses(getClass())
            .addKeepMainRule(Main.class)
            .addDontOptimize()
            .addKeepAttributeSourceFile()
            .addOptionsModification(
                options -> {
                  options.getTestingOptions().enableDexConstString20 = true;
                  options.getTestingOptions().forceDexContainerFormat = true;
                  options.getTestingOptions().collectIndexedItemsCallback =
                      DexConstString20LazyStringTest::fillStringPoolBeforeBoundary;
                  options.sourceFileProvider =
                      environment -> sourceFilePrefix + environment.getMapId();
                })
            .allowDiagnosticWarningMessages()
            .setMinApi(AndroidApiLevel.MAIN)
            .compileWithExpectedDiagnostics(
                diagnostics ->
                    diagnostics
                        .assertOnlyWarnings()
                        .assertWarningsMatch(
                            diagnosticType(UnsupportedAndroidApiLevelDiagnostic.class)))
            .inspect(
                inspector -> {
                  MethodSubject mainMethod = inspector.clazz(Main.class).mainMethod();
                  assertConstString16(findConstString(mainMethod, S_65534));
                  if (shiftsByOne) {
                    assertTrue(findConstString(mainMethod, S_65535).isConstString20());
                  } else {
                    assertConstString16(findConstString(mainMethod, S_65535));
                  }
                  assertTrue(findConstString(mainMethod, S_65536).isConstString20());
                })
            .writeSingleDexOutputToFile();
    return Files.readAllBytes(output);
  }

  private static void fillStringPoolBeforeBoundary(
      AppView<?> appView, DexProgramClass clazz, IndexedItemCollection indexedItemCollection) {
    assertEquals(Main.class.getTypeName(), clazz.getTypeName());
    // '#' (0x23) sorts after '!' (0x21) and before '$' (0x24) and all Java/DEX identifiers,
    // placing S_65534 at pre-lazy index 65534 and S_65535 at 65535.
    for (int i = 0; i < Constants.U16BIT_SIZE - 2; i++) {
      indexedItemCollection.addString(appView.dexItemFactory().createString("#" + i));
    }
  }

  private static DexInstructionSubject findConstString(MethodSubject method, String value) {
    return method
        .streamInstructions()
        .filter(i -> i.isConstString(value))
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

  static class Main {

    public static void main(String[] args) {
      System.out.println(S_65534);
      System.out.println(S_65535);
      System.out.println(S_65536);
    }
  }
}
