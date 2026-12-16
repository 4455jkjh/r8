// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.graph;

import it.unimi.dsi.fastutil.HashCommon;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Striped concurrent open-addressed hash table for canonical {@link DexField} instances.
 *
 * <p>All canonical fields live in 64 independently synchronized open-addressed stripes supporting
 * lock-free zero-allocation lookups ({@link #getOrCreate}) and immediate cross-thread visibility
 * without temporary {@link DexField} allocations or pending-to-committed migration.
 */
final class DexFieldStorage extends DexItemStorageBase<DexField, AtomicReferenceArray<DexField>> {

  DexFieldStorage() {
    super(AtomicReferenceArray::new);
  }

  @Override
  AtomicReferenceArray<DexField> getItems(AtomicReferenceArray<DexField> table) {
    return table;
  }

  @Override
  int getItemHash(AtomicReferenceArray<DexField> table, int index, DexField item) {
    return computeHash(item.holder, item.type, item.name);
  }

  @Override
  void setEntry(AtomicReferenceArray<DexField> table, int index, DexField item, int hash) {
    table.set(index, item);
  }

  @Override
  void setEntryLazy(AtomicReferenceArray<DexField> table, int index, DexField item, int hash) {
    table.lazySet(index, item);
  }

  private static int computeHash(DexType holder, DexType type, DexString name) {
    return holder.hashCode() + type.hashCode() * 7 + name.hashCode() * 31;
  }

  private static boolean matches(DexField existing, DexType holder, DexType type, DexString name) {
    return existing.name.isIdenticalTo(name)
        && existing.holder.isIdenticalTo(holder)
        && existing.type.isIdenticalTo(type);
  }

  DexField getOrCreate(
      DexType holder, DexType type, DexString name, boolean skipNameValidationForTesting) {
    int hash = computeHash(holder, type, name);
    int mix = HashCommon.mix(hash);
    Stripe<AtomicReferenceArray<DexField>> stripe = stripeFor(mix);
    DexField existing = probe(stripe.table, mix, holder, type, name);
    if (existing != null) {
      return existing;
    }
    return insertAfterMiss(stripe, hash, mix, holder, type, name, skipNameValidationForTesting);
  }

  private DexField insertAfterMiss(
      Stripe<AtomicReferenceArray<DexField>> stripe,
      int hash,
      int mix,
      DexType holder,
      DexType type,
      DexString name,
      boolean skipNameValidationForTesting) {
    synchronized (stripe) {
      AtomicReferenceArray<DexField> table = stripe.table;
      int mask = table.length() - 1;
      int pos = mix & mask;
      while (true) {
        DexField current = table.get(pos);
        if (current == null) {
          DexField candidate = new DexField(holder, type, name, skipNameValidationForTesting);
          insertAtEmptySlot(stripe, table, pos, candidate, hash, mix);
          return candidate;
        }
        if (matches(current, holder, type, name)) {
          return current;
        }
        pos = (pos + 1) & mask;
      }
    }
  }

  private static DexField probe(
      AtomicReferenceArray<DexField> table, int mix, DexType holder, DexType type, DexString name) {
    int mask = table.length() - 1;
    int pos = mix & mask;
    while (true) {
      DexField existing = table.get(pos);
      if (existing == null || matches(existing, holder, type, name)) {
        return existing;
      }
      pos = (pos + 1) & mask;
    }
  }
}
