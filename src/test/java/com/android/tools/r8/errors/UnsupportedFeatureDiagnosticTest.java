// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.errors;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.position.Position;
import com.android.tools.r8.utils.AndroidApiLevel;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class UnsupportedFeatureDiagnosticTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public UnsupportedFeatureDiagnosticTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  private static class TestUnsupportedFeatureDiagnostic extends UnsupportedFeatureDiagnostic {

    private final AndroidApiLevel apiLevel;

    TestUnsupportedFeatureDiagnostic(AndroidApiLevel apiLevel) {
      super("test-feature", apiLevel, Origin.unknown(), Position.UNKNOWN);
      this.apiLevel = apiLevel;
    }

    @Override
    public String getDiagnosticMessage() {
      return makeMessage(apiLevel, "Test feature", null);
    }
  }

  @Test
  public void testMajorApiLevel() {
    UnsupportedFeatureDiagnostic diagnostic =
        new TestUnsupportedFeatureDiagnostic(AndroidApiLevel.BAKLAVA);
    assertEquals(36, diagnostic.getSupportedApiLevel());
    assertEquals(36, diagnostic.getSupportedApiLevelMajor());
    assertEquals(0, diagnostic.getSupportedApiLevelMinor());
    assertThat(diagnostic.getDiagnosticMessage(), containsString("--min-api 36)"));
  }

  @Test
  public void testMinorApiLevel() {
    UnsupportedFeatureDiagnostic baklava1 =
        new TestUnsupportedFeatureDiagnostic(AndroidApiLevel.BAKLAVA_1);
    assertEquals(37, baklava1.getSupportedApiLevel());
    assertEquals(36, baklava1.getSupportedApiLevelMajor());
    assertEquals(1, baklava1.getSupportedApiLevelMinor());
    assertThat(baklava1.getDiagnosticMessage(), containsString("--min-api 36.1)"));

    UnsupportedFeatureDiagnostic cinnamonBun2 =
        new TestUnsupportedFeatureDiagnostic(AndroidApiLevel.CINNAMON_BUN_2);
    assertEquals(38, cinnamonBun2.getSupportedApiLevel());
    assertEquals(37, cinnamonBun2.getSupportedApiLevelMajor());
    assertEquals(2, cinnamonBun2.getSupportedApiLevelMinor());
    assertThat(cinnamonBun2.getDiagnosticMessage(), containsString("--min-api 37.2)"));
  }

  @Test
  public void testUnsupportedAtAllApiLevels() {
    UnsupportedFeatureDiagnostic diagnostic = new TestUnsupportedFeatureDiagnostic(null);
    assertEquals(-1, diagnostic.getSupportedApiLevel());
    assertEquals(-1, diagnostic.getSupportedApiLevelMajor());
    assertEquals(-1, diagnostic.getSupportedApiLevelMinor());
    assertThat(
        diagnostic.getDiagnosticMessage(),
        containsString("not supported at any API level known by the compiler"));
  }
}
