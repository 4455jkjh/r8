// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.errors;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.position.Position;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class IgnoredBackportMethodDiagnosticTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public IgnoredBackportMethodDiagnosticTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Test
  public void testMajorApiLevel() {
    DexItemFactory factory = new DexItemFactory();
    DexMethod method = factory.booleanMembers.compare;
    IgnoredBackportMethodDiagnostic diagnostic =
        new IgnoredBackportMethodDiagnostic(method, Origin.unknown(), Position.UNKNOWN, 36, 0);
    assertEquals(method.asMethodReference(), diagnostic.getIgnoredBackportMethod());
    assertNull(diagnostic.getIgnoredBackportField());
    assertEquals(36, diagnostic.getConfiguredMinApiLevel());
    assertEquals(36, diagnostic.getConfiguredMinApiLevelMajor());
    assertEquals(0, diagnostic.getConfiguredMinApiLevelMinor());
    assertThat(diagnostic.getDiagnosticMessage(), containsString("min-api 36 "));
  }

  @Test
  public void testMinorApiLevel() {
    DexItemFactory factory = new DexItemFactory();
    DexMethod method = factory.booleanMembers.compare;
    IgnoredBackportMethodDiagnostic baklava1 =
        new IgnoredBackportMethodDiagnostic(method, Origin.unknown(), Position.UNKNOWN, 36, 1);
    assertEquals(36, baklava1.getConfiguredMinApiLevel());
    assertEquals(36, baklava1.getConfiguredMinApiLevelMajor());
    assertEquals(1, baklava1.getConfiguredMinApiLevelMinor());
    assertThat(baklava1.getDiagnosticMessage(), containsString("min-api 36.1 "));

    DexField field = factory.androidOsBuildVersionMembers.SDK_INT_FULL;
    IgnoredBackportMethodDiagnostic cinnamonBun2 =
        new IgnoredBackportMethodDiagnostic(field, Origin.unknown(), Position.UNKNOWN, 37, 2);
    assertNull(cinnamonBun2.getIgnoredBackportMethod());
    assertEquals(field.asFieldReference(), cinnamonBun2.getIgnoredBackportField());
    assertEquals(37, cinnamonBun2.getConfiguredMinApiLevel());
    assertEquals(37, cinnamonBun2.getConfiguredMinApiLevelMajor());
    assertEquals(2, cinnamonBun2.getConfiguredMinApiLevelMinor());
    assertThat(cinnamonBun2.getDiagnosticMessage(), containsString("min-api 37.2 "));
  }

  @Test
  @SuppressWarnings("deprecation")
  public void testDeprecatedConstructor() {
    DexItemFactory factory = new DexItemFactory();
    DexMethod method = factory.booleanMembers.compare;
    IgnoredBackportMethodDiagnostic diagnostic =
        new IgnoredBackportMethodDiagnostic(method, Origin.unknown(), Position.UNKNOWN, 35);
    assertEquals(35, diagnostic.getConfiguredMinApiLevel());
    assertEquals(35, diagnostic.getConfiguredMinApiLevelMajor());
    assertEquals(0, diagnostic.getConfiguredMinApiLevelMinor());
    assertThat(diagnostic.getDiagnosticMessage(), containsString("min-api 35 "));
  }
}
