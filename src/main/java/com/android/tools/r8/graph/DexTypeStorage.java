// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.graph;

import it.unimi.dsi.fastutil.HashCommon;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Striped concurrent open-addressed hash table for canonical {@link DexType} instances.
 *
 * <p>All canonical types live in 64 independently synchronized open-addressed stripes supporting
 * lock-free lookups by {@link DexString} descriptor identity and immediate cross-thread visibility
 * without maintaining separate pending and committed maps.
 */
final class DexTypeStorage extends DexItemStorageBase<DexType, AtomicReferenceArray<DexType>> {

  DexTypeStorage() {
    super(AtomicReferenceArray::new);
  }

  @Override
  AtomicReferenceArray<DexType> getItems(AtomicReferenceArray<DexType> table) {
    return table;
  }

  @Override
  int getItemHash(AtomicReferenceArray<DexType> table, int index, DexType item) {
    return item.descriptor.hashCode();
  }

  @Override
  void setEntry(AtomicReferenceArray<DexType> table, int index, DexType item, int hash) {
    table.set(index, item);
  }

  @Override
  void setEntryLazy(AtomicReferenceArray<DexType> table, int index, DexType item, int hash) {
    table.lazySet(index, item);
  }

  DexType get(DexString descriptor) {
    int mix = HashCommon.mix(descriptor.hashCode());
    return probe(stripeFor(mix).table, mix, descriptor);
  }

  DexType getOrCreate(DexString descriptor, DexItemFactory factory) {
    assert !DexItemFactory.isInternalSentinel(descriptor);
    int hash = descriptor.hashCode();
    int mix = HashCommon.mix(hash);
    Stripe<AtomicReferenceArray<DexType>> stripe = stripeFor(mix);
    DexType existing = probe(stripe.table, mix, descriptor);
    if (existing != null) {
      return existing;
    }
    // Compute array element types outside the stripe lock to avoid nested stripe locking
    // deadlocks when an array type and its element type hash to different stripes.
    DexType elementType =
        descriptor.getFirstByteAsChar() == '['
            ? getOrCreate(descriptor.toArrayElementDescriptor(factory), factory)
            : null;
    return insertAfterMiss(stripe, hash, mix, descriptor, elementType);
  }

  private DexType insertAfterMiss(
      Stripe<AtomicReferenceArray<DexType>> stripe,
      int hash,
      int mix,
      DexString descriptor,
      DexType elementType) {
    synchronized (stripe) {
      AtomicReferenceArray<DexType> table = stripe.table;
      int mask = table.length() - 1;
      int pos = mix & mask;
      while (true) {
        DexType current = table.get(pos);
        if (current == null) {
          DexType candidate =
              elementType == null
                  ? new DexType(descriptor)
                  : new DexArrayType(descriptor, elementType);
          insertAtEmptySlot(stripe, table, pos, candidate, hash, mix);
          return candidate;
        }
        if (current.descriptor.isIdenticalTo(descriptor)) {
          return current;
        }
        pos = (pos + 1) & mask;
      }
    }
  }

  private static DexType probe(AtomicReferenceArray<DexType> table, int mix, DexString descriptor) {
    int mask = table.length() - 1;
    int pos = mix & mask;
    while (true) {
      DexType existing = table.get(pos);
      if (existing == null || existing.descriptor.isIdenticalTo(descriptor)) {
        return existing;
      }
      pos = (pos + 1) & mask;
    }
  }
}
