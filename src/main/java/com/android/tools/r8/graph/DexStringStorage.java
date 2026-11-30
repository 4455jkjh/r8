// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.graph;

import it.unimi.dsi.fastutil.HashCommon;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.BiPredicate;

/**
 * Striped concurrent open-addressed hash table for canonical {@link DexString} instances.
 *
 * <p>All canonical strings live in 64 independently synchronized open-addressed stripes supporting
 * lock-free zero-allocation ASCII lookups ({@link #get}) and immediate cross-thread visibility
 * without canonicalization key wrappers or pending-to-committed migration.
 */
final class DexStringStorage extends DexItemStorageBase<DexString, DexStringStorage.Table> {

  static final class Table {
    final AtomicReferenceArray<DexString> items;
    // Caches each entry's MUTF-8 content hash (Arrays.hashCode(item.content)) alongside its slot.
    // DexString uses identity hashCode(), so caching the content hash here avoids scanning
    // item.content byte arrays on probe collisions and during per-stripe rehashing.
    final int[] hashes;

    Table(int capacity) {
      items = new AtomicReferenceArray<>(capacity);
      hashes = new int[capacity];
    }
  }

  DexStringStorage() {
    super(Table::new);
  }

  @Override
  AtomicReferenceArray<DexString> getItems(Table table) {
    return table.items;
  }

  @Override
  int getItemHash(Table table, int index, DexString item) {
    return table.hashes[index];
  }

  @Override
  void setEntry(Table table, int index, DexString item, int hash) {
    // Write hashes[index] before the volatile set() so readers observing items.get(index) != null
    // see the matching hash and live inserts remain linearizable.
    table.hashes[index] = hash;
    table.items.set(index, item);
  }

  @Override
  void setEntryLazy(Table table, int index, DexString item, int hash) {
    table.hashes[index] = hash;
    table.items.lazySet(index, item);
  }

  DexString get(String source) {
    int asciiHash = DexString.tryComputeAsciiMutf8Hash(source);
    if (asciiHash != DexString.NON_ASCII_MUTF8_HASH) {
      return getAscii(source, asciiHash);
    }
    return get(DexString.encodeToMutf8(source));
  }

  private DexString get(byte[] content) {
    return get(content, Arrays.hashCode(content));
  }

  private DexString get(byte[] content, int hash) {
    int mix = HashCommon.mix(hash);
    return probe(stripeFor(mix).table, hash, mix, content, DexStringStorage::equalsContent);
  }

  private DexString getAscii(String source, int hash) {
    int mix = HashCommon.mix(hash);
    return probe(stripeFor(mix).table, hash, mix, source, DexString::isEqualToAscii);
  }

  DexString getOrCreate(int size, byte[] content) {
    return getOrCreate(size, content, Arrays.hashCode(content));
  }

  private DexString getOrCreate(int size, byte[] content, int hash) {
    int mix = HashCommon.mix(hash);
    Stripe<Table> stripe = stripeFor(mix);
    DexString existing = probe(stripe.table, hash, mix, content, DexStringStorage::equalsContent);
    if (existing != null) {
      return existing;
    }
    return insertAfterMiss(stripe, hash, mix, content, size);
  }

  DexString getOrCreate(String source) {
    int asciiHash = DexString.tryComputeAsciiMutf8Hash(source);
    if (asciiHash != DexString.NON_ASCII_MUTF8_HASH) {
      return getOrCreateAscii(source, asciiHash);
    }
    return getOrCreate(source.length(), DexString.encodeToMutf8(source));
  }

  private DexString getOrCreateAscii(String source, int hash) {
    int mix = HashCommon.mix(hash);
    Stripe<Table> stripe = stripeFor(mix);
    DexString existing = probe(stripe.table, hash, mix, source, DexString::isEqualToAscii);
    if (existing != null) {
      return existing;
    }
    return insertAfterMiss(
        stripe, hash, mix, DexString.encodeAsciiToMutf8(source), source.length());
  }

  /**
   * Looks up or creates a canonical {@link DexString} from the NUL-terminated MUTF-8 slice {@code
   * buffer[start..end)}, where {@code hash} must equal {@code
   * Arrays.hashCode(Arrays.copyOfRange(buffer, start, end))} (i.e., {@code h = 31 * h + b} starting
   * from {@code 1} over all bytes in {@code [start, end)}, including the trailing NUL).
   */
  DexString getOrCreateSlice(int size, byte[] buffer, int start, int end, int hash) {
    int mix = HashCommon.mix(hash);
    Stripe<Table> stripe = stripeFor(mix);
    DexString existing = probeSlice(stripe.table, hash, mix, buffer, start, end);
    if (existing != null) {
      return existing;
    }
    byte[] content = Arrays.copyOfRange(buffer, start, end);
    assert hash == Arrays.hashCode(content);
    return insertAfterMiss(stripe, hash, mix, content, size);
  }

  private DexString insertAfterMiss(
      Stripe<Table> stripe, int hash, int mix, byte[] content, int size) {
    synchronized (stripe) {
      Table table = stripe.table;
      AtomicReferenceArray<DexString> items = table.items;
      int[] hashes = table.hashes;
      int mask = hashes.length - 1;
      int pos = mix & mask;
      while (true) {
        DexString current = items.get(pos);
        if (current == null) {
          DexString candidate = new DexString(size, content);
          insertAtEmptySlot(stripe, table, pos, candidate, hash, mix);
          return candidate;
        }
        if (hashes[pos] == hash && Arrays.equals(current.content, content)) {
          return current;
        }
        pos = (pos + 1) & mask;
      }
    }
  }

  private static <K> DexString probe(
      Table table, int hash, int mix, K key, BiPredicate<DexString, K> matcher) {
    AtomicReferenceArray<DexString> items = table.items;
    int[] hashes = table.hashes;
    int mask = hashes.length - 1;
    int pos = mix & mask;
    while (true) {
      DexString existing = items.get(pos);
      if (existing == null) {
        return null;
      }
      if (hashes[pos] == hash && matcher.test(existing, key)) {
        return existing;
      }
      pos = (pos + 1) & mask;
    }
  }

  private static boolean equalsContent(DexString existing, byte[] content) {
    return Arrays.equals(existing.content, content);
  }

  private static DexString probeSlice(
      Table table, int hash, int mix, byte[] buffer, int start, int end) {
    AtomicReferenceArray<DexString> items = table.items;
    int[] hashes = table.hashes;
    int mask = hashes.length - 1;
    int pos = mix & mask;
    while (true) {
      DexString existing = items.get(pos);
      if (existing == null) {
        return null;
      }
      if (hashes[pos] == hash && equalsSlice(existing.content, buffer, start, end)) {
        return existing;
      }
      pos = (pos + 1) & mask;
    }
  }

  private static boolean equalsSlice(byte[] content, byte[] buffer, int start, int end) {
    int length = end - start;
    if (content.length != length) {
      return false;
    }
    for (int i = 0; i < length; i++) {
      if (content[i] != buffer[start + i]) {
        return false;
      }
    }
    return true;
  }
}
