// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.classmerging.vertical;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.NeverClassInline;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.lens.GraphLens;
import com.android.tools.r8.utils.internal.BooleanBox;
import com.android.tools.r8.verticalclassmerging.VerticalClassMergerGraphLens;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class VerticalClassMergerSourceFileGraphLensTest extends TestBase {

  private static final String CUSTOM_SOURCE_FILE = "CustomSuper.java";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void test() throws Exception {
    BooleanBox checked = new BooleanBox();
    testForR8(parameters)
        .addProgramClasses(Main.class, Sub.class)
        .addProgramClassFileData(
            transformer(Super.class).setSourceFile(CUSTOM_SOURCE_FILE).transform())
        .addKeepMainRule(Main.class)
        .enableInliningAnnotations()
        .enableNeverClassInliningAnnotations()
        .addOptionsModification(
            options -> {
              options.getVerticalClassMergerOptions().disableInitial();
              options.getTestingOptions().mergedClassesProvenanceConsumer =
                  (appView, provenance) -> {
                    checked.set();
                    verifyMergedSourceFiles(appView);
                  };
            })
        .compile()
        .inspect(
            inspector -> {
              assertThat(inspector.clazz(Super.class), isAbsent());
              assertThat(inspector.clazz(Sub.class), isPresent());
            })
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("42");
    assertTrue(checked.isTrue());
  }

  private void verifyMergedSourceFiles(AppView<?> appView) {
    VerticalClassMergerGraphLens vcmLens =
        appView.graphLens().asNonIdentityLens().find(GraphLens::isVerticalClassMergerLens);
    assertNotNull(vcmLens);
    DexItemFactory factory = appView.dexItemFactory();
    GraphLens previousLens = vcmLens.getPrevious();
    GraphLens identityLens = GraphLens.getIdentityLens();
    DexType preVcmSuper = previousLens.lookupType(toDexType(Super.class, factory), identityLens);
    DexType preVcmSub = previousLens.lookupType(toDexType(Sub.class, factory), identityLens);
    assertEquals(
        factory.createString(CUSTOM_SOURCE_FILE), vcmLens.getSourceFileForMergedClass(preVcmSuper));
    assertNull(vcmLens.getSourceFileForMergedClass(preVcmSub));
  }

  abstract static class Super {
    final int x;

    Super(int x) {
      this.x = x;
    }
  }

  @NeverClassInline
  static class Sub extends Super {
    Sub(int x) {
      super(x);
    }

    @NeverInline
    void print() {
      System.out.println(x);
    }
  }

  static class Main {
    public static void main(String[] args) {
      new Sub(args.length + 42).print();
    }
  }
}
