// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.optimize.enums;

import static com.android.tools.r8.utils.codeinspector.CodeMatchers.invokesMethodWithName;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertFalse;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import com.android.tools.r8.AlwaysInline;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.enumunboxing.EnumUnboxingTestBase;
import com.android.tools.r8.graph.AccessFlags;
import com.android.tools.r8.synthesis.SyntheticItemsTestUtils;
import com.android.tools.r8.utils.internal.BooleanUtils;
import java.io.IOException;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class EnumUnboxingWithStoreStoreFenceTest extends EnumUnboxingTestBase {

  private final TestParameters parameters;
  private final boolean enumValueOptimization;
  private final EnumKeepRules enumKeepRules;

  @Parameters(name = "{0} valueOpt: {1} keep: {2}")
  public static List<Object[]> data() {
    return buildParameters(
        getTestParameters().withAllRuntimesAndApiLevels().build(),
        BooleanUtils.values(),
        getAllEnumKeepRules());
  }

  public EnumUnboxingWithStoreStoreFenceTest(
      TestParameters parameters, boolean enumValueOptimization, EnumKeepRules enumKeepRules) {
    this.parameters = parameters;
    this.enumValueOptimization = enumValueOptimization;
    this.enumKeepRules = enumKeepRules;
  }

  private static byte[] getTransformedMyEnum() throws IOException, NoSuchFieldException {
    return transformer(MyEnum.class)
        .setAccessFlags(MyEnum.class.getDeclaredField("f"), AccessFlags::setFinal)
        .transform();
  }

  @Test
  public void testRuntime() throws Exception {
    assumeFalse(enumValueOptimization);
    assumeTrue(enumKeepRules.isNone());
    testForRuntime(parameters)
        .addProgramClasses(Main.class)
        .addProgramClassFileData(getTransformedMyEnum())
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("0", "1", "0");
  }

  @Test
  public void testEnumUnboxing() throws Exception {
    testForR8(parameters.getBackend())
        .addProgramClasses(Main.class)
        .addProgramClassFileData(getTransformedMyEnum())
        .addKeepMainRule(Main.class)
        .addKeepRules(enumKeepRules.getKeepRules())
        .addEnumUnboxingInspector(
            inspector ->
                inspector.assertUnboxedIf(
                    parameters.canInlineConstructorsWithFinalFields(), MyEnum.class))
        .enableAlwaysInliningAnnotations()
        .addOptionsModification(opt -> enableEnumOptions(opt, enumValueOptimization))
        .setMinApi(parameters)
        .compile()
        .inspect(
            inspector -> {
              assertFalse(
                  inspector
                      .clazz(SyntheticItemsTestUtils.syntheticStoreStoreFenceClass(Main.class))
                      .isPresent());
              assertFalse(
                  inspector
                      .clazz(SyntheticItemsTestUtils.syntheticStoreStoreFenceClass(MyEnum.class))
                      .isPresent());
              assertFalse(
                  inspector
                      .clazz(SyntheticItemsTestUtils.syntheticUnsafeClass(Main.class))
                      .isPresent());
              assertFalse(
                  inspector
                      .clazz(SyntheticItemsTestUtils.syntheticUnsafeClass(MyEnum.class))
                      .isPresent());
              inspector.forAllClasses(
                  clazz -> {
                    assertFalse(clazz.getOriginalTypeName().endsWith("StoreStoreFence"));
                    assertFalse(clazz.getOriginalTypeName().endsWith("Unsafe"));
                    assertFalse(clazz.getOriginalTypeName().contains("$$ExternalSynthetic"));
                    clazz.forAllMethods(
                        method ->
                            assertThat(method, not(invokesMethodWithName("storeStoreFence"))));
                  });
            })
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("0", "1", "0");
  }

  enum MyEnum {
    A(false),
    B(false);

    /* final */ int f; // Will be final.

    @AlwaysInline
    MyEnum(boolean init) {
      if (init) {
        this.f = 42;
        if (this.f == 0) {
          this.f = 1;
        }
      }
    }
  }

  static class Main {

    public static void main(String[] args) {
      MyEnum a = System.currentTimeMillis() > 0 ? MyEnum.A : MyEnum.B;
      MyEnum b = System.currentTimeMillis() > 0 ? MyEnum.B : MyEnum.A;
      System.out.println(a.ordinal());
      System.out.println(b.ordinal());
      System.out.println(MyEnum.values()[args.length].ordinal());
    }
  }
}
