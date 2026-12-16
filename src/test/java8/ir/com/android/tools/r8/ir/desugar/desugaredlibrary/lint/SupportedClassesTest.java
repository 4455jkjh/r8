// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.desugar.desugaredlibrary.lint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ir.desugar.desugaredlibrary.lint.SupportedClasses.FieldAnnotation;
import com.android.tools.r8.ir.desugar.desugaredlibrary.lint.SupportedClasses.MemberAnnotation;
import com.android.tools.r8.ir.desugar.desugaredlibrary.lint.SupportedClasses.MethodAnnotation;
import com.android.tools.r8.utils.AndroidApiLevel;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class SupportedClassesTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public SupportedClassesTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Test
  public void testCombineMethodAnnotationContiguity() {
    // Contiguous across major and minor versions.
    MethodAnnotation combined =
        MethodAnnotation.createMissingInMinApi(AndroidApiLevel.V)
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA))
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA_1))
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.CINNAMON_BUN));
    assertRange(combined, AndroidApiLevel.V, AndroidApiLevel.CINNAMON_BUN);

    // Reverse order merge across minor version.
    MethodAnnotation reversed =
        MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA_1)
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA));
    assertRange(reversed, AndroidApiLevel.BAKLAVA, AndroidApiLevel.BAKLAVA_1);

    // Multi-element range merges in both directions.
    MethodAnnotation lowerRange =
        MethodAnnotation.createMissingInMinApi(AndroidApiLevel.V)
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA));
    MethodAnnotation upperRange =
        MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA_1)
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.CINNAMON_BUN));
    assertRange(lowerRange.combine(upperRange), AndroidApiLevel.V, AndroidApiLevel.CINNAMON_BUN);
    assertRange(upperRange.combine(lowerRange), AndroidApiLevel.V, AndroidApiLevel.CINNAMON_BUN);

    // Last known API level into MAIN (both directions).
    MethodAnnotation latestToMain =
        MethodAnnotation.createMissingInMinApi(AndroidApiLevel.LATEST)
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.MAIN));
    assertRange(latestToMain, AndroidApiLevel.LATEST, AndroidApiLevel.MAIN);
    MethodAnnotation mainToLatest =
        MethodAnnotation.createMissingInMinApi(AndroidApiLevel.MAIN)
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.LATEST));
    assertRange(mainToLatest, AndroidApiLevel.LATEST, AndroidApiLevel.MAIN);

    // Non-contiguous singletons: skipping intervening minor levels.
    assertCannotCombineMethod(AndroidApiLevel.BAKLAVA, AndroidApiLevel.CINNAMON_BUN);
    assertCannotCombineMethod(AndroidApiLevel.CINNAMON_BUN, AndroidApiLevel.CINNAMON_BUN_2);
    assertCannotCombineMethod(AndroidApiLevel.CINNAMON_BUN_1, AndroidApiLevel.MAIN);
    assertCannotCombineMethod(AndroidApiLevel.CINNAMON_BUN_2, AndroidApiLevel.MAIN);

    // Non-contiguous multi-element ranges.
    MethodAnnotation distantUpper =
        MethodAnnotation.createMissingInMinApi(AndroidApiLevel.CINNAMON_BUN)
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.CINNAMON_BUN_1));
    assertCannotCombineMethod(lowerRange, distantUpper);

    // Duplicate and overlapping ranges.
    assertCannotCombineMethod(AndroidApiLevel.BAKLAVA, AndroidApiLevel.BAKLAVA);
    assertCannotCombineMethod(lowerRange, lowerRange);
    MethodAnnotation overlapping =
        MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA)
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA_1));
    assertCannotCombineMethod(lowerRange, overlapping);
    assertCannotCombineMethod(combined, overlapping);

    // EXTENSION and inverted ranges are disallowed.
    assertThrows(
        IllegalArgumentException.class,
        () -> MethodAnnotation.createMissingInMinApi(AndroidApiLevel.EXTENSION));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new MethodAnnotation(
                false, false, false, true, AndroidApiLevel.BAKLAVA_1, AndroidApiLevel.BAKLAVA));
  }

  @Test
  public void testCombineMethodAnnotationWithNonRangeFlags() {
    MethodAnnotation range =
        MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA)
            .combine(MethodAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA_1));

    // Combining a range with MISSING_FROM_LATEST_ANDROID_JAR in both directions.
    MethodAnnotation rangeThenMissing =
        range.combine(MethodAnnotation.getMissingFromLatestAndroidJar());
    assertRange(rangeThenMissing, AndroidApiLevel.BAKLAVA, AndroidApiLevel.BAKLAVA_1);
    assertTrue(rangeThenMissing.missingFromLatestAndroidJar);
    assertFalse(rangeThenMissing.parallelStreamMethod);
    assertFalse(rangeThenMissing.covariantReturnSupported);

    MethodAnnotation missingThenRange =
        MethodAnnotation.getMissingFromLatestAndroidJar().combine(range);
    assertRange(missingThenRange, AndroidApiLevel.BAKLAVA, AndroidApiLevel.BAKLAVA_1);
    assertTrue(missingThenRange.missingFromLatestAndroidJar);
    assertFalse(missingThenRange.parallelStreamMethod);
    assertFalse(missingThenRange.covariantReturnSupported);

    // Extending a range that already carries a non-range flag preserves the flag.
    MethodAnnotation extended =
        rangeThenMissing.combine(
            MethodAnnotation.createMissingInMinApi(AndroidApiLevel.CINNAMON_BUN));
    assertRange(extended, AndroidApiLevel.BAKLAVA, AndroidApiLevel.CINNAMON_BUN);
    assertTrue(extended.missingFromLatestAndroidJar);

    // Combining two non-range flags leaves the range absent.
    MethodAnnotation flagsOnly =
        MethodAnnotation.getMissingFromLatestAndroidJar()
            .combine(MethodAnnotation.getParallelStreamMethod());
    assertFalse(flagsOnly.isUnsupportedInMinApiRange());
    assertNull(flagsOnly.getMinRange());
    assertNull(flagsOnly.getMaxRange());
    assertTrue(flagsOnly.missingFromLatestAndroidJar);
    assertTrue(flagsOnly.parallelStreamMethod);
  }

  @Test
  public void testCombineFieldAnnotation() {
    FieldAnnotation lowerRange =
        FieldAnnotation.createMissingInMinApi(AndroidApiLevel.V)
            .combine(FieldAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA));
    FieldAnnotation upperRange =
        FieldAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA_1)
            .combine(FieldAnnotation.createMissingInMinApi(AndroidApiLevel.CINNAMON_BUN));

    // Multi-element range merges in both directions.
    assertRange(lowerRange.combine(upperRange), AndroidApiLevel.V, AndroidApiLevel.CINNAMON_BUN);
    assertRange(upperRange.combine(lowerRange), AndroidApiLevel.V, AndroidApiLevel.CINNAMON_BUN);

    // Combining with DEFAULT in both directions.
    assertRange(
        lowerRange.combine(FieldAnnotation.getDefault()),
        AndroidApiLevel.V,
        AndroidApiLevel.BAKLAVA);
    assertRange(
        FieldAnnotation.getDefault().combine(lowerRange),
        AndroidApiLevel.V,
        AndroidApiLevel.BAKLAVA);

    // Non-contiguous, duplicate, and overlapping ranges.
    assertCannotCombineField(
        FieldAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA),
        FieldAnnotation.createMissingInMinApi(AndroidApiLevel.CINNAMON_BUN));
    assertCannotCombineField(lowerRange, lowerRange);
    FieldAnnotation overlapping =
        FieldAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA)
            .combine(FieldAnnotation.createMissingInMinApi(AndroidApiLevel.BAKLAVA_1));
    assertCannotCombineField(lowerRange, overlapping);

    // EXTENSION and inverted ranges are disallowed.
    assertThrows(
        IllegalArgumentException.class,
        () -> FieldAnnotation.createMissingInMinApi(AndroidApiLevel.EXTENSION));
    assertThrows(
        IllegalArgumentException.class,
        () -> new FieldAnnotation(true, AndroidApiLevel.BAKLAVA_1, AndroidApiLevel.BAKLAVA));
  }

  private static void assertRange(
      MemberAnnotation annotation, AndroidApiLevel expectedMin, AndroidApiLevel expectedMax) {
    assertTrue(annotation.isUnsupportedInMinApiRange());
    assertSame(expectedMin, annotation.getMinRange());
    assertSame(expectedMax, annotation.getMaxRange());
  }

  private static void assertCannotCombineMethod(AndroidApiLevel first, AndroidApiLevel second) {
    assertCannotCombineMethod(
        MethodAnnotation.createMissingInMinApi(first),
        MethodAnnotation.createMissingInMinApi(second));
  }

  private static void assertCannotCombineMethod(MethodAnnotation first, MethodAnnotation second) {
    RuntimeException forward = assertThrows(RuntimeException.class, () -> first.combine(second));
    assertEquals(expectedCannotMergeMessage(first, second), forward.getMessage());
    RuntimeException reverse = assertThrows(RuntimeException.class, () -> second.combine(first));
    assertEquals(expectedCannotMergeMessage(second, first), reverse.getMessage());
  }

  private static void assertCannotCombineField(FieldAnnotation first, FieldAnnotation second) {
    RuntimeException forward = assertThrows(RuntimeException.class, () -> first.combine(second));
    assertEquals(expectedCannotMergeMessage(first, second), forward.getMessage());
    RuntimeException reverse = assertThrows(RuntimeException.class, () -> second.combine(first));
    assertEquals(expectedCannotMergeMessage(second, first), reverse.getMessage());
  }

  private static String expectedCannotMergeMessage(
      MemberAnnotation first, MemberAnnotation second) {
    return "Cannot merge ranges ["
        + first.getMinRange()
        + ", "
        + first.getMaxRange()
        + "] and ["
        + second.getMinRange()
        + ", "
        + second.getMaxRange()
        + "].";
  }
}
