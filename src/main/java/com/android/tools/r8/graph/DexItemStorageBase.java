// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.graph;

import it.unimi.dsi.fastutil.HashCommon;
import java.util.ArrayList;
import java.util.Collection;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.IntFunction;

/**
 * Base class for 64-stripe concurrent open-addressed hash tables storing canonical {@link DexItem}
 * instances.
 *
 * <p>Subclasses define the per-stripe table representation {@code T} (for example {@link
 * AtomicReferenceArray} directly or a table wrapper holding parallel metadata arrays) and keep
 * lock-free lookup probing inline on concrete types, while sharing stripe allocation, slot
 * insertion, rehashing, and collection here.
 */
abstract class DexItemStorageBase<I extends DexItem, T> {

  private static final int STRIPE_BITS = 6;
  private static final int STRIPE_COUNT = 1 << STRIPE_BITS;
  private static final int STRIPE_SHIFT = Integer.SIZE - STRIPE_BITS;
  private static final int INITIAL_CAPACITY = 16;
  private static final float LOAD_FACTOR = 0.75f;

  static final class Stripe<T> {
    volatile T table;
    int count = 0;
    int maxFill;

    Stripe(T table, int capacity) {
      this.table = table;
      this.maxFill = computeMaxFill(capacity);
    }
  }

  private final Stripe<T>[] stripes;
  private final IntFunction<T> tableFactory;

  DexItemStorageBase(IntFunction<T> tableFactory) {
    @SuppressWarnings("unchecked")
    Stripe<T>[] stripes = (Stripe<T>[]) new Stripe<?>[STRIPE_COUNT];
    for (int i = 0; i < STRIPE_COUNT; i++) {
      stripes[i] = new Stripe<>(tableFactory.apply(INITIAL_CAPACITY), INITIAL_CAPACITY);
    }
    this.stripes = stripes;
    this.tableFactory = tableFactory;
  }

  private static int computeMaxFill(int capacity) {
    return Math.min((int) (capacity * LOAD_FACTOR), capacity - 1);
  }

  final Stripe<T> stripeFor(int mix) {
    return stripes[mix >>> STRIPE_SHIFT];
  }

  abstract AtomicReferenceArray<I> getItems(T table);

  abstract int getItemHash(T table, int index, I item);

  abstract void setEntry(T table, int index, I item, int hash);

  abstract void setEntryLazy(T table, int index, I item, int hash);

  final void insertAtEmptySlot(
      Stripe<T> stripe, T table, int pos, I candidate, int candidateHash, int candidateMix) {
    assert Thread.holdsLock(stripe);
    assert candidateMix == HashCommon.mix(candidateHash);
    if (stripe.count >= stripe.maxFill) {
      rehashAndInsert(stripe, table, candidate, candidateHash, candidateMix);
    } else {
      setEntry(table, pos, candidate, candidateHash);
      stripe.count++;
    }
  }

  final Collection<I> collectAll() {
    int estimatedSize = 0;
    for (Stripe<T> stripe : stripes) {
      estimatedSize += stripe.count;
    }
    ArrayList<I> result = new ArrayList<>(estimatedSize);
    for (Stripe<T> stripe : stripes) {
      AtomicReferenceArray<I> items = getItems(stripe.table);
      for (int i = 0, length = items.length(); i < length; i++) {
        I item = items.get(i);
        if (item != null) {
          result.add(item);
        }
      }
    }
    return result;
  }

  private void rehashAndInsert(
      Stripe<T> stripe, T oldTable, I candidate, int candidateHash, int candidateMix) {
    AtomicReferenceArray<I> oldItems = getItems(oldTable);
    int oldCapacity = oldItems.length();
    int newCapacity = oldCapacity << 1;
    assert Integer.bitCount(newCapacity) == 1;
    assert newCapacity != Integer.MIN_VALUE;
    T newTable = tableFactory.apply(newCapacity);
    AtomicReferenceArray<I> newItems = getItems(newTable);
    int newMask = newCapacity - 1;
    // Use get() and lazySet() (both Android API 1) on oldTable (frozen under synchronized(stripe))
    // and unpublished newTable; lazySet() avoids StoreLoad fences during resize and is ordered
    // before the volatile stripe.table publish.
    for (int i = 0; i < oldCapacity; i++) {
      I item = oldItems.get(i);
      if (item == null) {
        continue;
      }
      int itemHash = getItemHash(oldTable, i, item);
      int pos = HashCommon.mix(itemHash) & newMask;
      while (newItems.get(pos) != null) {
        pos = (pos + 1) & newMask;
      }
      setEntryLazy(newTable, pos, item, itemHash);
    }
    int candidatePos = candidateMix & newMask;
    while (newItems.get(candidatePos) != null) {
      candidatePos = (candidatePos + 1) & newMask;
    }
    setEntryLazy(newTable, candidatePos, candidate, candidateHash);
    stripe.count++;
    stripe.maxFill = computeMaxFill(newCapacity);
    stripe.table = newTable;
  }
}
