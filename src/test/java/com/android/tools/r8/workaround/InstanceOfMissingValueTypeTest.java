// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.workaround;

import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.google.common.collect.ImmutableList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class InstanceOfMissingValueTypeTest extends TestBase {

  private static final List<String> EXPECTED =
      ImmutableList.of("cast-other: false", "cast-sub: true", "missing-super: true");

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
        .addInnerClasses(getClass())
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines(EXPECTED);
  }

  @Test
  public void testD8() throws Exception {
    parameters.assumeDexRuntime();
    testForD8(parameters)
        .addProgramClasses(
            Main.class, Base.class, Sub.class, Other.class, SubWithMissingSuper.class)
        .compile()
        .addRunClasspathClasses(MissingInterface.class, MissingSuper.class)
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines(EXPECTED);
  }

  @Test
  public void testR8() throws Exception {
    testForR8(parameters)
        .addProgramClasses(
            Main.class, Base.class, Sub.class, Other.class, SubWithMissingSuper.class)
        .addKeepMainRule(Main.class)
        .addKeepClassAndMembersRules(Base.class)
        .addDontWarn(MissingInterface.class, MissingSuper.class)
        .enableInliningAnnotations()
        .compile()
        .addRunClasspathClasses(MissingInterface.class, MissingSuper.class)
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines(EXPECTED);
  }

  public interface MissingInterface {}

  public static class Base {}

  public static class MissingSuper extends Base {}

  public static class Sub extends Base implements MissingInterface {}

  public static class Other implements MissingInterface {}

  public static class SubWithMissingSuper extends MissingSuper {}

  public static class Main {

    @NeverInline
    public static boolean checkCastToMissing(Object o) {
      MissingInterface m = (MissingInterface) o;
      return m instanceof Base;
    }

    @NeverInline
    public static boolean checkMissingSuper(SubWithMissingSuper s) {
      return s instanceof Base;
    }

    public static void main(String[] args) {
      System.out.println("cast-other: " + checkCastToMissing(new Other()));
      System.out.println("cast-sub: " + checkCastToMissing(new Sub()));
      System.out.println("missing-super: " + checkMissingSuper(new SubWithMissingSuper()));
    }
  }
}
