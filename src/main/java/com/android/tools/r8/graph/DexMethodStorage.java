// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.graph;

import it.unimi.dsi.fastutil.HashCommon;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Striped concurrent open-addressed hash table for canonical {@link DexMethod} instances.
 *
 * <p>All canonical methods live in 64 independently synchronized open-addressed stripes supporting
 * lock-free zero-allocation lookups ({@link #getOrCreate}) and immediate cross-thread visibility
 * without temporary {@link DexMethod} allocations or pending-to-committed migration.
 */
final class DexMethodStorage
    extends DexItemStorageBase<DexMethod, AtomicReferenceArray<DexMethod>> {

  DexMethodStorage() {
    super(AtomicReferenceArray::new);
  }

  @Override
  AtomicReferenceArray<DexMethod> getItems(AtomicReferenceArray<DexMethod> table) {
    return table;
  }

  @Override
  int getItemHash(AtomicReferenceArray<DexMethod> table, int index, DexMethod item) {
    return computeHash(item.holder, item.proto, item.name);
  }

  @Override
  void setEntry(AtomicReferenceArray<DexMethod> table, int index, DexMethod item, int hash) {
    table.set(index, item);
  }

  @Override
  void setEntryLazy(AtomicReferenceArray<DexMethod> table, int index, DexMethod item, int hash) {
    table.lazySet(index, item);
  }

  private static int computeHash(DexType holder, DexProto proto, DexString name) {
    return holder.hashCode() * 7 + proto.hashCode() * 29 + name.hashCode() * 31;
  }

  private static boolean matches(
      DexMethod existing, DexType holder, DexProto proto, DexString name) {
    return existing.name.isIdenticalTo(name)
        && existing.holder.isIdenticalTo(holder)
        && existing.proto.isIdenticalTo(proto);
  }

  DexMethod getOrCreate(
      DexType holder, DexProto proto, DexString name, boolean skipNameValidationForTesting) {
    int hash = computeHash(holder, proto, name);
    int mix = HashCommon.mix(hash);
    Stripe<AtomicReferenceArray<DexMethod>> stripe = stripeFor(mix);
    DexMethod existing = probe(stripe.table, mix, holder, proto, name);
    if (existing != null) {
      return existing;
    }
    return insertAfterMiss(stripe, hash, mix, holder, proto, name, skipNameValidationForTesting);
  }

  private DexMethod insertAfterMiss(
      Stripe<AtomicReferenceArray<DexMethod>> stripe,
      int hash,
      int mix,
      DexType holder,
      DexProto proto,
      DexString name,
      boolean skipNameValidationForTesting) {
    synchronized (stripe) {
      AtomicReferenceArray<DexMethod> table = stripe.table;
      int mask = table.length() - 1;
      int pos = mix & mask;
      while (true) {
        DexMethod current = table.get(pos);
        if (current == null) {
          DexMethod candidate = new DexMethod(holder, proto, name, skipNameValidationForTesting);
          insertAtEmptySlot(stripe, table, pos, candidate, hash, mix);
          return candidate;
        }
        if (matches(current, holder, proto, name)) {
          return current;
        }
        pos = (pos + 1) & mask;
      }
    }
  }

  private static DexMethod probe(
      AtomicReferenceArray<DexMethod> table,
      int mix,
      DexType holder,
      DexProto proto,
      DexString name) {
    int mask = table.length() - 1;
    int pos = mix & mask;
    while (true) {
      DexMethod existing = table.get(pos);
      if (existing == null || matches(existing, holder, proto, name)) {
        return existing;
      }
      pos = (pos + 1) & mask;
    }
  }
}
