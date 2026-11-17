// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.optimize.unsafe;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ir.optimize.unsafe.SyntheticUnsafeMethodTemplates.AndroidOsBuildVersionStub;
import com.android.tools.r8.ir.optimize.unsafe.SyntheticUnsafeMethodTemplates.UnsafeStub;
import com.android.tools.r8.ir.optimize.unsafe.SyntheticUnsafeMethodTemplates.VarHandleStub;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class SyntheticUnsafeClassInitializerTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void testMissingUnsafeField() throws Exception {
    testForRuntime(parameters)
        .addProgramClasses(
            SyntheticUnsafeMethodTemplates.class,
            UnsafeStub.class,
            AndroidOsBuildVersionStub.class,
            VarHandleStub.class,
            MissingUnsafeMain.class)
        .run(parameters.getRuntime(), MissingUnsafeMain.class)
        .assertSuccessWithOutputLines("Couldn't find the Unsafe");
  }

  @Test
  public void testFallbackUnsafeField() throws Exception {
    testForRuntime(parameters)
        .addProgramClasses(
            SyntheticUnsafeMethodTemplates.class,
            AndroidOsBuildVersionStub.class,
            VarHandleStub.class,
            FallbackUnsafeMain.class)
        .addProgramClassFileData(
            transformer(UnsafeStubWithFallbackField.class)
                .setClassDescriptor(descriptor(UnsafeStub.class))
                .transform())
        .run(parameters.getRuntime(), FallbackUnsafeMain.class)
        .assertSuccessWithOutputLines("true");
  }

  public static class UnsafeStubWithFallbackField {

    public static final UnsafeStubWithFallbackField CUSTOM_UNSAFE =
        new UnsafeStubWithFallbackField();
  }

  static class MissingUnsafeMain {

    public static void main(String[] args) {
      try {
        SyntheticUnsafeMethodTemplates.classInitializer();
        System.out.println("unexpected success");
      } catch (UnsupportedOperationException e) {
        System.out.println(e.getMessage());
      }
    }
  }

  static class FallbackUnsafeMain {

    public static void main(String[] args) {
      SyntheticUnsafeMethodTemplates.classInitializer();
      System.out.println(SyntheticUnsafeMethodTemplates.unsafe != null);
    }
  }
}
