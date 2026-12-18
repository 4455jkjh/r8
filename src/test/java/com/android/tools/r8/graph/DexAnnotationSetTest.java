// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.graph;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class DexAnnotationSetTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public DexAnnotationSetTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Test
  public void testFindDuplicateEntryType() {
    DexItemFactory factory = new DexItemFactory();
    DexType a = factory.createType("LA;");
    DexType b = factory.createType("LB;");
    DexType c = factory.createType("LC;");
    DexType d = factory.createType("LD;");
    DexType e = factory.createType("LE;");

    // Sizes 0, 1, 2, 3, 4, 5 with no duplicates.
    assertNull(DexAnnotationSet.findDuplicateEntryType(DexAnnotation.EMPTY_ARRAY));
    assertNull(DexAnnotationSet.findDuplicateEntryType(annotations(a)));
    assertNull(DexAnnotationSet.findDuplicateEntryType(annotations(a, b)));
    assertNull(DexAnnotationSet.findDuplicateEntryType(annotations(a, b, c)));
    assertNull(DexAnnotationSet.findDuplicateEntryType(annotations(a, b, c, d)));
    assertNull(DexAnnotationSet.findDuplicateEntryType(annotations(a, b, c, d, e)));

    // Duplicates in size 2, 3, 4 (pairwise fast path) and 5+ (hash set path).
    assertEquals(a, DexAnnotationSet.findDuplicateEntryType(annotations(a, a)));
    assertEquals(b, DexAnnotationSet.findDuplicateEntryType(annotations(a, b, b)));
    assertEquals(a, DexAnnotationSet.findDuplicateEntryType(annotations(a, b, a)));
    assertEquals(b, DexAnnotationSet.findDuplicateEntryType(annotations(a, b, c, b)));
    // When multiple duplicates exist, return the first repeated entry in left-to-right order.
    assertEquals(b, DexAnnotationSet.findDuplicateEntryType(annotations(a, b, b, a)));
    assertEquals(c, DexAnnotationSet.findDuplicateEntryType(annotations(a, b, c, d, e, c)));
    assertEquals(b, DexAnnotationSet.findDuplicateEntryType(annotations(a, b, c, d, b, a)));
  }

  private static DexAnnotation[] annotations(DexType... types) {
    DexAnnotation[] result = new DexAnnotation[types.length];
    for (int i = 0; i < types.length; i++) {
      result[i] =
          new DexAnnotation(
              DexAnnotation.VISIBILITY_RUNTIME,
              new DexEncodedAnnotation(types[i], DexAnnotationElement.EMPTY_ARRAY));
    }
    return result;
  }
}
