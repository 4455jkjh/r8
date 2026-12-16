// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.graph;

import it.unimi.dsi.fastutil.HashCommon;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * Striped concurrent open-addressed hash table for canonical {@link DexProto} instances.
 *
 * <p>All canonical protos live in 64 independently synchronized open-addressed stripes supporting
 * lock-free zero-allocation lookups without temporary {@link DexProto} allocations or
 * pending-to-committed migration.
 */
final class DexProtoStorage extends DexItemStorageBase<DexProto, DexProtoStorage.Table> {

  private static final BiPredicate<DexType[], DexType[]> EQUALS_ARRAY = Arrays::equals;

  static final class Table {
    final AtomicReferenceArray<DexProto> items;
    // Caches each entry's structural hash alongside its slot, matching DexStringStorage.Table.
    // DexProto uses identity hashCode(), so caching the structural hash here avoids dereferencing
    // colliding DexProto entries and recomputing parameter hashes during probing and per-stripe
    // rehashing.
    final int[] hashes;

    Table(int capacity) {
      items = new AtomicReferenceArray<>(capacity);
      hashes = new int[capacity];
    }
  }

  DexProtoStorage() {
    super(Table::new);
  }

  @Override
  AtomicReferenceArray<DexProto> getItems(Table table) {
    return table.items;
  }

  @Override
  int getItemHash(Table table, int index, DexProto item) {
    return table.hashes[index];
  }

  @Override
  void setEntry(Table table, int index, DexProto item, int hash) {
    // Write hashes[index] before the volatile set() so readers observing items.get(index) != null
    // see the matching hash and live inserts remain linearizable.
    table.hashes[index] = hash;
    table.items.set(index, item);
  }

  @Override
  void setEntryLazy(Table table, int index, DexProto item, int hash) {
    table.hashes[index] = hash;
    table.items.lazySet(index, item);
  }

  private static int computeHash(DexType returnType, int parametersHash) {
    return returnType.hashCode() * 7 + parametersHash * 13;
  }

  private static int computeHash(DexType returnType, DexType[] parameters) {
    return computeHash(returnType, Arrays.hashCode(parameters));
  }

  @SuppressWarnings("NonApiType")
  private static int computeParametersHash(ArrayList<DexType> parameters) {
    int parametersHash = 1;
    for (int i = 0, size = parameters.size(); i < size; i++) {
      parametersHash = 31 * parametersHash + parameters.get(i).hashCode();
    }
    return parametersHash;
  }

  DexProto getOrCreate(DexType returnType) {
    return getOrCreate(returnType, DexTypeList.empty());
  }

  // Inline probe/insertAfterMiss rather than delegating to the generic helper so hits avoid
  // allocating the capturing `ignored -> parameters` lambda.
  DexProto getOrCreate(DexType returnType, DexTypeList parameters) {
    int hash = computeHash(returnType, parameters.values);
    int mix = HashCommon.mix(hash);
    Stripe<Table> stripe = stripeFor(mix);
    DexProto existing = probe(stripe.table, hash, mix, returnType, parameters.values, EQUALS_ARRAY);
    if (existing != null) {
      return existing;
    }
    return insertAfterMiss(
        stripe, hash, mix, returnType, parameters.values, EQUALS_ARRAY, ignored -> parameters);
  }

  DexProto getOrCreate(DexType returnType, DexType[] parameters) {
    if (parameters.length == 0) {
      return getOrCreate(returnType);
    }
    return getOrCreate(
        returnType,
        parameters,
        computeHash(returnType, parameters),
        EQUALS_ARRAY,
        DexTypeList::create);
  }

  @SuppressWarnings("NonApiType")
  DexProto getOrCreate(DexType returnType, ArrayList<DexType> parameters) {
    if (parameters.isEmpty()) {
      return getOrCreate(returnType);
    }
    return getOrCreate(
        returnType,
        parameters,
        computeHash(returnType, computeParametersHash(parameters)),
        DexProtoStorage::equalsParameters,
        DexTypeList::create);
  }

  private <P> DexProto getOrCreate(
      DexType returnType,
      P parameters,
      int hash,
      BiPredicate<DexType[], P> parametersMatcher,
      Function<P, DexTypeList> typeListFactory) {
    int mix = HashCommon.mix(hash);
    Stripe<Table> stripe = stripeFor(mix);
    DexProto existing = probe(stripe.table, hash, mix, returnType, parameters, parametersMatcher);
    if (existing != null) {
      return existing;
    }
    return insertAfterMiss(
        stripe, hash, mix, returnType, parameters, parametersMatcher, typeListFactory);
  }

  private <P> DexProto insertAfterMiss(
      Stripe<Table> stripe,
      int hash,
      int mix,
      DexType returnType,
      P parameters,
      BiPredicate<DexType[], P> parametersMatcher,
      Function<P, DexTypeList> typeListFactory) {
    synchronized (stripe) {
      Table table = stripe.table;
      AtomicReferenceArray<DexProto> items = table.items;
      int[] hashes = table.hashes;
      int mask = hashes.length - 1;
      int pos = mix & mask;
      while (true) {
        DexProto current = items.get(pos);
        if (current == null) {
          DexProto candidate = new DexProto(returnType, typeListFactory.apply(parameters));
          insertAtEmptySlot(stripe, table, pos, candidate, hash, mix);
          return candidate;
        }
        if (hashes[pos] == hash
            && current.returnType.isIdenticalTo(returnType)
            && parametersMatcher.test(current.parameters.values, parameters)) {
          return current;
        }
        pos = (pos + 1) & mask;
      }
    }
  }

  private static <P> DexProto probe(
      Table table,
      int hash,
      int mix,
      DexType returnType,
      P parameters,
      BiPredicate<DexType[], P> parametersMatcher) {
    AtomicReferenceArray<DexProto> items = table.items;
    int[] hashes = table.hashes;
    int mask = hashes.length - 1;
    int pos = mix & mask;
    while (true) {
      DexProto existing = items.get(pos);
      if (existing == null) {
        return null;
      }
      if (hashes[pos] == hash
          && existing.returnType.isIdenticalTo(returnType)
          && parametersMatcher.test(existing.parameters.values, parameters)) {
        return existing;
      }
      pos = (pos + 1) & mask;
    }
  }

  @SuppressWarnings("NonApiType")
  private static boolean equalsParameters(DexType[] values, ArrayList<DexType> parameters) {
    if (values.length != parameters.size()) {
      return false;
    }
    for (int i = 0; i < values.length; i++) {
      if (values[i].isNotIdenticalTo(parameters.get(i))) {
        return false;
      }
    }
    return true;
  }
}
