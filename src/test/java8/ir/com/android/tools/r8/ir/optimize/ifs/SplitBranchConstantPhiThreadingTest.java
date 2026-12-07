// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.optimize.ifs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.cf.code.CfIf;
import com.android.tools.r8.cf.code.CfInstruction;
import com.android.tools.r8.cf.code.CfLabel;
import com.android.tools.r8.cf.code.CfTryCatch;
import com.android.tools.r8.dex.code.DexConst16;
import com.android.tools.r8.dex.code.DexConst4;
import com.android.tools.r8.dex.code.DexFormat21t;
import com.android.tools.r8.dex.code.DexGoto;
import com.android.tools.r8.dex.code.DexGoto16;
import com.android.tools.r8.dex.code.DexGoto32;
import com.android.tools.r8.dex.code.DexIfEqz;
import com.android.tools.r8.dex.code.DexIfNez;
import com.android.tools.r8.dex.code.DexInstruction;
import com.android.tools.r8.graph.CfCode;
import com.android.tools.r8.graph.Code;
import com.android.tools.r8.graph.DexCode;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.google.common.collect.Sets;
import it.unimi.dsi.fastutil.ints.Int2ReferenceMap;
import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

// Regression test for b/586975883 (#6): jumps into the constant arm of a phi that only feeds an if
// are threaded to the known successor of the if, unless other phis or debug locals are involved.
@RunWith(Parameterized.class)
public class SplitBranchConstantPhiThreadingTest extends TestBase {

  private static final String[] EXPECTED = {
    "-1", "-1", "8", "-1", "2", "1", "2", "2", "1", "2", "1", "2", "1", "2", "2", "2", "1", "1",
    "2", "2", "15", "2", "1", "1", "2", "2", "2", "1", "1", "2", "1", "3", "6", "5"
  };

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
        .addInnerClasses(SplitBranchConstantPhiThreadingTest.class)
        .run(parameters.getRuntime(), TestClass.class)
        .assertSuccessWithOutputLines(EXPECTED);
  }

  @Test
  public void testR8() throws Exception {
    testR8(CompilationMode.RELEASE);
  }

  @Test
  public void testR8Debug() throws Exception {
    testR8(CompilationMode.DEBUG);
  }

  @Test
  public void testD8() throws Exception {
    parameters.assumeDexRuntime();
    testD8(CompilationMode.RELEASE);
  }

  @Test
  public void testD8Debug() throws Exception {
    parameters.assumeDexRuntime();
    testD8(CompilationMode.DEBUG);
  }

  private void testR8(CompilationMode mode) throws Exception {
    testForR8(parameters)
        .addInnerClasses(SplitBranchConstantPhiThreadingTest.class)
        .addKeepRules(
            "-keep class " + TestClass.class.getTypeName() + " { public static *** *(...); }")
        .applyIf(mode.isDebug(), b -> b.addKeepAllAttributes())
        .setMode(mode)
        .run(parameters.getRuntime(), TestClass.class)
        .assertSuccessWithOutputLines(EXPECTED)
        .inspect(inspector -> inspect(inspector, mode, true));
  }

  private void testD8(CompilationMode mode) throws Exception {
    testForD8(parameters)
        .addInnerClasses(SplitBranchConstantPhiThreadingTest.class)
        .setMode(mode)
        .run(parameters.getRuntime(), TestClass.class)
        .assertSuccessWithOutputLines(EXPECTED)
        .inspect(inspector -> inspect(inspector, mode, false));
  }

  private void inspect(CodeInspector inspector, CompilationMode mode, boolean isR8) {
    ClassSubject testClass = inspector.clazz(TestClass.class);
    if (mode.isDebug()) {
      // Phis without a local variable are rewritten in debug mode.
      assertConstNumber(testClass, "unnamedTernary", 0, false);
      // Named locals, including the constant compared against, can be modified in the debugger.
      assertConstNumber(testClass, "namedLocal", 0, true);
      assertConstNumber(testClass, "namedAllConstantLocal", 0, true);
      assertConstNumber(testClass, "compareConstant", 7, true);
      assertConstNumber(testClass, "compareNamedConstant", 7, true);
      if (parameters.isCfRuntime()) {
        assertTrue(
            testClass
                .uniqueMethodWithOriginalName("namedLocal")
                .getLocalVariableTable()
                .getEntries()
                .stream()
                .anyMatch(entry -> entry.name.equals("flag")));
      }
      return;
    }
    // The constant arms jump directly to the corresponding successor of the if, so the constant
    // is dead.
    assertConstNumber(testClass, "unnamedTernary", 0, false);
    assertConstNumber(testClass, "namedLocal", 0, false);
    assertConstNumber(testClass, "catchConstantArm", 0, false);
    assertConstNumber(testClass, "threeArmPartial", 0, false);
    assertConstNumber(testClass, "compareConstant", 7, false);
    assertConstNumber(testClass, "compareNamedConstant", 7, false);
    assertEquals(
        0, countConstantConditions(testClass.uniqueMethodWithOriginalName("loopConstantArm")));
    // Phis in other blocks than the if, or other phis in the if block, prevent the rewriting
    // (b/334275655).
    assertConstNumber(testClass, "chainedPhis", 0, true);
    assertConstNumber(testClass, "twoPhisInIfBlock", 0, true);
    if (isR8) {
      MethodSubject inlinedBoolPhi = testClass.uniqueMethodWithOriginalName("inlinedBoolPhi");
      assertEquals(0, countConstantConditions(inlinedBoolPhi));
      if (parameters.isCfRuntime()) {
        assertEquals(0, countBranchesOverGoto(inlinedBoolPhi.getMethod().getCode().asCfCode()));
      }
    }
  }

  private static void assertConstNumber(
      ClassSubject testClass, String name, long value, boolean expected) {
    assertEquals(
        name,
        expected,
        testClass
            .uniqueMethodWithOriginalName(name)
            .streamInstructions()
            .anyMatch(instruction -> instruction.isConstNumber(value)));
  }

  // Counts constants flowing into a zero-test if, directly or through a goto.
  private static int countConstantConditions(MethodSubject method) {
    Code code = method.getMethod().getCode();
    return code.isCfCode()
        ? countConstantConditions(code.asCfCode())
        : countConstantConditions(code.asDexCode());
  }

  private static int countConstantConditions(CfCode code) {
    List<CfInstruction> instructions = code.getInstructions();
    int count = 0;
    for (int i = 0; i < instructions.size(); i++) {
      if (instructions.get(i).isConstNumber()) {
        CfInstruction user = next(instructions, i);
        if (user != null && user.isGoto()) {
          user = next(instructions, instructions.indexOf(user.getTarget()));
        }
        if (user instanceof CfIf) {
          count++;
        }
      }
    }
    return count;
  }

  private static int countConstantConditions(DexCode code) {
    DexInstruction[] instructions = code.getInstructions();
    Int2ReferenceMap<DexInstruction> instructionsByOffset = new Int2ReferenceOpenHashMap<>();
    for (DexInstruction instruction : instructions) {
      instructionsByOffset.put(instruction.getOffset(), instruction);
    }
    int count = 0;
    for (int i = 0; i < instructions.length - 1; i++) {
      int register;
      if (instructions[i] instanceof DexConst4) {
        register = ((DexConst4) instructions[i]).A;
      } else if (instructions[i] instanceof DexConst16) {
        register = ((DexConst16) instructions[i]).AA;
      } else {
        continue;
      }
      DexInstruction user = instructions[i + 1];
      if (user instanceof DexGoto || user instanceof DexGoto16 || user instanceof DexGoto32) {
        user = instructionsByOffset.get(user.getOffset() + user.getTargets()[0]);
      }
      if ((user instanceof DexIfEqz || user instanceof DexIfNez)
          && ((DexFormat21t) user).AA == register) {
        count++;
      }
    }
    return count;
  }

  // Counts `if L; goto M; L:` where the goto has no other predecessor, which should be
  // `if !L M; L:`.
  private static int countBranchesOverGoto(CfCode code) {
    Set<CfInstruction> targets = Sets.newIdentityHashSet();
    for (CfTryCatch tryCatch : code.getTryCatchRanges()) {
      targets.addAll(tryCatch.getTargets());
    }
    List<CfInstruction> instructions = code.getInstructions();
    for (CfInstruction instruction : instructions) {
      if (instruction.isJump()) {
        instruction.forEachNormalTarget(targets::add, null);
      }
    }
    int count = 0;
    for (int i = 0; i < instructions.size(); i++) {
      if (!instructions.get(i).isConditionalJump()) {
        continue;
      }
      int gotoIndex = i + 1;
      while (gotoIndex < instructions.size()
          && isNonInstruction(instructions.get(gotoIndex))
          && !targets.contains(instructions.get(gotoIndex))) {
        gotoIndex++;
      }
      if (gotoIndex == instructions.size() || !instructions.get(gotoIndex).isGoto()) {
        continue;
      }
      CfLabel target = instructions.get(i).getTarget();
      for (int j = gotoIndex + 1;
          j < instructions.size() && isNonInstruction(instructions.get(j));
          j++) {
        if (instructions.get(j) == target) {
          count++;
          break;
        }
      }
    }
    return count;
  }

  // Returns the first instruction after index that is not a label, a frame or a position.
  private static CfInstruction next(List<CfInstruction> instructions, int index) {
    for (int i = index + 1; i < instructions.size(); i++) {
      if (!isNonInstruction(instructions.get(i))) {
        return instructions.get(i);
      }
    }
    return null;
  }

  private static boolean isNonInstruction(CfInstruction instruction) {
    return instruction.isLabel() || instruction.isFrame() || instruction.isPosition();
  }

  interface IntPred {
    boolean test(int value);
  }

  interface IntOp {
    int apply(int value);
  }

  static class TestClass {

    private static boolean complexCheck(int x, int y, IntPred p) {
      if (p.test(x) || p.test(y)) {
        return false;
      }
      int sum = 0;
      for (int i = x; i < y; i++) {
        sum ^= i;
      }
      return p.test(sum);
    }

    public static int inlinedBoolPhi(int x, int y, IntPred p) {
      if (complexCheck(x, y, p)) {
        return x + y;
      }
      return -1;
    }

    public static int compareConstant(int x, IntOp f) {
      int r = x > 0 ? 7 : f.apply(x);
      if (r == 42) {
        return 1;
      }
      return 2;
    }

    public static int compareNamedConstant(int x, IntOp f) {
      int expected = 42;
      if ((x > 0 ? 7 : f.apply(x)) == expected) {
        return 1;
      }
      return 2;
    }

    public static int unnamedTernary(int x, IntPred p) {
      if (x < 0 ? false : p.test(x)) {
        return 1;
      }
      return 2;
    }

    public static int namedLocal(int x, IntPred p) {
      boolean flag;
      if (x < 0) {
        flag = false;
      } else {
        flag = p.test(x);
      }
      if (flag) {
        return 1;
      }
      return 2;
    }

    public static int namedAllConstantLocal(int x) {
      boolean flag;
      if (x < 0) {
        flag = false;
      } else {
        flag = true;
      }
      if (flag) {
        return 1;
      }
      return 2;
    }

    public static int catchConstantArm(int x, IntPred p) {
      boolean b;
      try {
        b = p.test(x);
      } catch (IllegalStateException e) {
        b = false;
      }
      if (b) {
        return 1;
      }
      return 2;
    }

    public static int loopConstantArm(int[] a, IntPred inRange) {
      int i = 0;
      int sum = 0;
      boolean again;
      do {
        sum += a[i++];
        if (sum == 3) {
          again = true;
        } else {
          again = inRange.test(i);
        }
      } while (again);
      return sum;
    }

    public static int threeArmPartial(int x, IntPred p, IntPred q) {
      boolean b;
      if (x < 0) {
        b = false;
      } else if (x < 10) {
        b = p.test(x);
      } else {
        b = q.test(x);
      }
      if (b) {
        return 1;
      }
      return 2;
    }

    public static int chainedPhis(int x, int y, IntPred p) {
      boolean b;
      if (x < 0) {
        b = false;
      } else {
        boolean c;
        if (y < 0) {
          c = true;
        } else {
          c = p.test(y);
        }
        b = c;
      }
      if (b) {
        return 1;
      }
      return 2;
    }

    // The shape of b/334275655: retargeting the constant arm of c to the loop exit would bypass
    // the definition of c, which is used after the loop.
    public static int chainedPhiUsedDownstream(int x, IntPred p) {
      boolean c;
      if (x < 0) {
        c = false;
      } else {
        c = p.test(x);
      }
      boolean b = c;
      while (b) {
        b = p.test(x);
      }
      return c ? 1 : 2;
    }

    public static int twoPhisInIfBlock(int x, IntPred p) {
      boolean b;
      int acc;
      if (x < 0) {
        b = false;
        acc = 3;
      } else {
        b = p.test(x);
        acc = 5;
      }
      if (b) {
        return acc + 1;
      }
      return acc;
    }

    public static void main(String[] args) {
      IntPred isSeven =
          v -> {
            if (v < -100) {
              throw new IllegalStateException();
            }
            return v == 7;
          };
      System.out.println(inlinedBoolPhi(7, 8, isSeven));
      System.out.println(inlinedBoolPhi(0, 7, isSeven));
      System.out.println(inlinedBoolPhi(3, 5, isSeven));
      System.out.println(inlinedBoolPhi(2, 6, isSeven));
      System.out.println(compareConstant(1, v -> v));
      System.out.println(compareConstant(-1, v -> 42));
      System.out.println(compareConstant(-2, v -> v));
      System.out.println(compareNamedConstant(1, v -> v));
      System.out.println(compareNamedConstant(-1, v -> 42));
      System.out.println(unnamedTernary(-1, isSeven));
      System.out.println(unnamedTernary(7, isSeven));
      System.out.println(unnamedTernary(3, isSeven));
      System.out.println(namedLocal(7, isSeven));
      System.out.println(namedLocal(3, isSeven));
      System.out.println(namedLocal(-7, isSeven));
      System.out.println(namedAllConstantLocal(-1));
      System.out.println(namedAllConstantLocal(1));
      System.out.println(catchConstantArm(7, isSeven));
      System.out.println(catchConstantArm(3, isSeven));
      System.out.println(catchConstantArm(-101, isSeven));
      int[] a = {1, 2, 4, 8};
      System.out.println(loopConstantArm(a, v -> v < a.length));
      System.out.println(threeArmPartial(-1, isSeven, isSeven));
      System.out.println(threeArmPartial(7, isSeven, isSeven));
      System.out.println(threeArmPartial(17, isSeven, v -> v == 17));
      System.out.println(threeArmPartial(12, isSeven, isSeven));
      System.out.println(chainedPhis(-1, 0, isSeven));
      System.out.println(chainedPhis(0, 3, isSeven));
      System.out.println(chainedPhis(0, -1, isSeven));
      System.out.println(chainedPhis(0, 7, isSeven));
      int[] calls = {0};
      IntPred countdown = v -> ++calls[0] < 3;
      System.out.println(chainedPhiUsedDownstream(-1, countdown));
      System.out.println(chainedPhiUsedDownstream(0, countdown));
      System.out.println(twoPhisInIfBlock(-1, isSeven));
      System.out.println(twoPhisInIfBlock(7, isSeven));
      System.out.println(twoPhisInIfBlock(3, isSeven));
    }
  }
}
