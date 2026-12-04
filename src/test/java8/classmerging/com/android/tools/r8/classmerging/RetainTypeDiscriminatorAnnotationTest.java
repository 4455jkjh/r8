// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.classmerging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.references.Reference;
import com.android.tools.r8.utils.codeinspector.AnnotationSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import java.nio.file.Path;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

@RunWith(Parameterized.class)
public class RetainTypeDiscriminatorAnnotationTest extends TestBase {

  private static final String typeDiscriminatorTypeName =
      "dalvik.annotation.debug.TypeDiscriminator";

  private final TestParameters parameters;

  @Parameterized.Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  public RetainTypeDiscriminatorAnnotationTest(TestParameters parameters) {
    this.parameters = parameters;
  }

  private void inspect(CodeInspector inspector) {
    assertEquals(1, inspector.clazz(Merged.class).annotations().size());
    AnnotationSubject typeDiscriminator =
        inspector.clazz(Merged.class).annotation(typeDiscriminatorTypeName);
    assertTrue(typeDiscriminator.isPresent());
    assertEquals(0, typeDiscriminator.isVisible()); // 0 is CLASS visibility.
  }

  @Test
  public void testD8() throws Exception {
    for (CompilationMode mode : CompilationMode.values()) {
      Path dex =
          testForD8(parameters)
              .addProgramClassFileData(
                  transformer(Merged.class)
                      .setAnnotation(
                          builder ->
                              builder
                                  .setAnnotationClass(
                                      Reference.classFromTypeName(typeDiscriminatorTypeName))
                                  .setArray("value", "a"))
                      .transform())
              .setMode(mode)
              .compile()
              .inspect(this::inspect)
              .writeToZip();

      testForD8(parameters).addProgramFiles(dex).compile().inspect(this::inspect);
    }
  }

  public static class Merged {
    byte a;
  }
}
