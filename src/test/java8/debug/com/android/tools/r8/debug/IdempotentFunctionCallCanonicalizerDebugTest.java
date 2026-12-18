// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.debug;

import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper.DexVm.Version;
import com.android.tools.r8.utils.AndroidApiLevel;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

// Regression test for b/592681734.
@RunWith(Parameterized.class)
public class IdempotentFunctionCallCanonicalizerDebugTest extends DebugTestBase {

  @Parameter public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters()
        .withDexRuntimesStartingFromIncluding(Version.V8_1_0)
        .withCfRuntimes()
        .withApiLevel(AndroidApiLevel.B)
        .build();
  }

  @Test
  public void testBreakpointsNotHoistedBeforeEarlierLines() throws Throwable {
    String className = TestClass.class.getTypeName();
    String fileName = "IdempotentFunctionCallCanonicalizerDebugTest.java";
    // Line numbers in TestClass.test below.
    int firstCallLine = 58;
    int boxedCallLine = 59;
    runDebugTest(
        testForRuntime(parameters).addInnerClasses(getClass()).debugConfig(parameters.getRuntime()),
        className,
        breakpoint(className, "main"),
        run(),
        breakpoint(className, "test", firstCallLine),
        breakpoint(className, "test", boxedCallLine),
        run(),
        checkLine(fileName, firstCallLine),
        run(),
        checkLine(fileName, boxedCallLine),
        run());
  }

  public static class TestClass {
    public static void main(String[] args) {
      test();
    }

    public static void test() {
      useInt(1, 1);
      useObjects(1, 1, 1, 1);
    }

    public static void useInt(int a, int b) {}

    public static void useObjects(Object a, Object b, Object c, Object d) {}
  }
}
