// Copyright (c) 2020, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.utils.structural;

import com.android.tools.r8.utils.structural.StructuralItem.CompareToAccept;

/**
 * Default implementation for defining compareTo on a structural type.
 *
 * <p>Internally this is using CompareToVisitorWithTypeEquivalence with the identity map, but should
 * not be assumed to have that implementation.
 */
public class DefaultCompareToVisitor {

  private static final CompareToVisitorWithSyntheticEquivalence INSTANCE =
      new CompareToVisitorWithSyntheticEquivalence(t -> t, m -> m);

  @SuppressWarnings("ReferenceEquality")
  public static <T> int run(T item1, T item2, StructuralMapping<T> visit) {
    if (item1 == item2) {
      return 0;
    }
    return INSTANCE.visit(item1, item2, visit);
  }

  @SuppressWarnings("ReferenceEquality")
  public static <T> int run(T item1, T item2, CompareToAccept<T> compareToAccept) {
    if (item1 == item2) {
      return 0;
    }
    return compareToAccept.acceptCompareTo(item1, item2, INSTANCE);
  }
}
