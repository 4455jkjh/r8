// Copyright (c) 2016, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.dex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.graph.DexItem;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.graph.DexType;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class DexItemFactoryTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public DexItemFactoryTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Test
  public void commonItems() {
    DexItemFactory factory = new DexItemFactory();

    Object[] data =
        new Object[] {
          "B", factory.byteDescriptor, factory.byteType,
          "C", factory.charDescriptor, factory.charType,
          "D", factory.doubleDescriptor, factory.doubleType,
          "F", factory.floatDescriptor, factory.floatType,
          "I", factory.intDescriptor, factory.intType,
          "J", factory.longDescriptor, factory.longType,
          "S", factory.shortDescriptor, factory.shortType,
          "V", factory.voidDescriptor, factory.voidType,
          "Z", factory.booleanDescriptor, factory.booleanType,
          "Ljava/lang/String;", factory.stringDescriptor, factory.stringType,
          "Ljava/lang/Object;", factory.objectDescriptor, factory.objectType,
        };

    for (int i = 0; i < data.length; i += 3) {
      DexString string1 = factory.createString((String) data[i]);
      DexString string2 = factory.createString((String) data[i]);
      DexItem type1 = factory.createType(string1);
      DexItem type2 = factory.createType(string2);
      DexItem expectedDexString = (DexString) data[i + 1];
      DexItem expectedDexType = (DexType) data[i + 2];

      assertSame(expectedDexString, string1);
      assertSame(expectedDexString, string2);
      assertSame(expectedDexType, type1);
      assertSame(expectedDexType, type2);
    }
  }

  @Test
  public void getPrimitiveTypeName() {
    DexItemFactory factory = new DexItemFactory();
    assertEquals("boolean", factory.booleanType.getName());
    assertEquals("byte", factory.byteType.getName());
    assertEquals("short", factory.shortType.getName());
    assertEquals("char", factory.charType.getName());
    assertEquals("int", factory.intType.getName());
    assertEquals("float", factory.floatType.getName());
    assertEquals("long", factory.longType.getName());
    assertEquals("double", factory.doubleType.getName());
  }

  @Test
  public void stringAndTypeIdentityAndCanonicalization() {
    DexItemFactory factory1 = new DexItemFactory();
    DexItemFactory factory2 = new DexItemFactory();

    DexString s1 = factory1.createString("Lfoo/Bar;");
    DexString s2 = factory2.createString("Lfoo/Bar;");
    assertNotEquals(s1, s2);
    assertEquals(System.identityHashCode(s1), s1.hashCode());
    assertSame(s1, factory1.createString("Lfoo/Bar;"));
    assertSame(s1, factory1.lookupString("Lfoo/Bar;"));
    assertTrue(s1.isEqualToAscii("Lfoo/Bar;"));
    assertFalse(s1.isEqualToAscii("Lfoo/Baz;"));

    DexType t1 = factory1.createType(s1);
    DexType t2 = factory2.createType(s2);
    assertNotEquals(t1, t2);
    assertEquals(System.identityHashCode(t1), t1.hashCode());
    assertSame(t1, factory1.createType("Lfoo/Bar;"));
    assertSame(t1, factory1.lookupType(s1));

    assertEquals(-1, Arrays.hashCode(DexString.encodeToMutf8("SfaNaFg")));
    assertEquals(DexString.NON_ASCII_MUTF8_HASH, DexString.tryComputeAsciiMutf8Hash("SfaNaFg"));

    String[] samples =
        new String[] {"", "\u0000", "a\u0000b", "\u00e6\u00f8\u00e5", "\ud800\udc00", "SfaNaFg"};
    List<DexString> expectedPending = new ArrayList<>();
    for (String sample : samples) {
      DexString fromString = factory1.createString(sample);
      DexString fromBytes = factory1.createString(sample.length(), DexString.encodeToMutf8(sample));
      assertSame(fromString, fromBytes);
      assertSame(fromString, factory1.lookupString(sample));
      expectedPending.add(fromString);
    }

    DexString malformedEmpty = factory1.createString(0, new byte[0]);
    assertNotEquals(factory1.emptyString, malformedEmpty);
    assertSame(malformedEmpty, factory1.createString(0, new byte[0]));
    assertTrue(factory1.emptyString.isEqualToAscii(""));
    assertFalse(malformedEmpty.isEqualToAscii(""));
    assertNull(factory1.lookupString("not_present_pending"));

    factory1.commitPendingItems();

    for (int i = 0; i < samples.length; i++) {
      String sample = samples[i];
      DexString expected = expectedPending.get(i);
      assertSame(expected, factory1.createString(sample));
      assertSame(expected, factory1.createString(sample.length(), DexString.encodeToMutf8(sample)));
      assertSame(expected, factory1.lookupString(sample));
    }
    assertSame(malformedEmpty, factory1.createString(0, new byte[0]));
    assertSame(t1, factory1.lookupType(s1));
    assertSame(t1, factory1.createType(s1));
    assertNull(factory1.lookupString("not_present_committed"));

    List<DexString> bulkAscii = new ArrayList<>();
    for (int i = 0; i < 250; i++) {
      bulkAscii.add(factory1.createString("Lcom/example/Generated" + i + ";"));
    }
    factory1.commitPendingItems();
    for (int i = 0; i < 250; i++) {
      String value = "Lcom/example/Generated" + i + ";";
      assertSame(bulkAscii.get(i), factory1.createString(value));
      assertSame(bulkAscii.get(i), factory1.lookupString(value));
    }
    assertSame(s1, factory1.createString("Lfoo/Bar;"));
    assertSame(t1, factory1.lookupType(s1));
  }

  @FunctionalInterface
  private interface ConcurrentWorker {
    void run(int threadIndex) throws Exception;
  }

  private static void runConcurrently(int threadCount, ConcurrentWorker worker) throws Exception {
    ExecutorService executor = Executors.newFixedThreadPool(threadCount);
    CyclicBarrier startBarrier = new CyclicBarrier(threadCount);
    List<Future<?>> futures = new ArrayList<>(threadCount);
    try {
      for (int t = 0; t < threadCount; t++) {
        int threadIndex = t;
        futures.add(
            executor.submit(
                () -> {
                  startBarrier.await(30, TimeUnit.SECONDS);
                  worker.run(threadIndex);
                  return null;
                }));
      }
      for (Future<?> future : futures) {
        future.get(60, TimeUnit.SECONDS);
      }
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  public void concurrentStringCreationAndRehashing() throws Exception {
    DexItemFactory factory = new DexItemFactory();
    int threadCount = 8;
    int asciiCount = 4096;
    int utf8Count = 256;
    int nulCount = 64;
    List<String> inputList = new ArrayList<>(asciiCount + utf8Count + nulCount + 2);
    for (int i = 0; i < asciiCount; i++) {
      inputList.add("Lcom/example/ConcurrentString" + i + ";");
    }
    for (int i = 0; i < utf8Count; i++) {
      inputList.add("\u00e6\u00f8\u00e5_" + i);
    }
    for (int i = 0; i < nulCount; i++) {
      inputList.add("a\u0000b_" + i);
    }
    inputList.add("SfaNaFg");
    inputList.add("");

    int totalCount = inputList.size();
    String[] inputs = inputList.toArray(new String[0]);
    byte[][] encodedInputs = new byte[totalCount][];
    for (int i = 0; i < totalCount; i++) {
      encodedInputs[i] = DexString.encodeToMutf8(inputs[i]);
    }

    DexString[][] results = new DexString[threadCount][totalCount];
    runConcurrently(
        threadCount,
        threadIndex -> {
          boolean sameKeyRacers = threadIndex < threadCount / 2;
          int strideOffset =
              sameKeyRacers ? 0 : (threadIndex * (totalCount / threadCount)) % totalCount;
          boolean reverseOrder = !sameKeyRacers && (threadIndex & 1) == 1;
          boolean useEncodedOverload = (threadIndex & 1) == 1;
          for (int step = 0; step < totalCount; step++) {
            int idx =
                reverseOrder
                    ? (totalCount - 1 - ((strideOffset + step) % totalCount))
                    : ((strideOffset + step) % totalCount);
            DexString created =
                useEncodedOverload
                    ? factory.createString(inputs[idx].length(), encodedInputs[idx])
                    : factory.createString(inputs[idx]);
            assertNotNull(created);
            assertSame(created, factory.lookupString(inputs[idx]));
            results[threadIndex][idx] = created;
          }
        });

    Set<DexString> distinct = new ReferenceOpenHashSet<>();
    for (int i = 0; i < totalCount; i++) {
      DexString canonical = results[0][i];
      assertNotNull(canonical);
      assertTrue(distinct.add(canonical));
      for (int t = 1; t < threadCount; t++) {
        assertSame(canonical, results[t][i]);
      }
      assertSame(canonical, factory.lookupString(inputs[i]));
      assertSame(canonical, factory.createString(inputs[i]));
      assertSame(canonical, factory.createString(inputs[i].length(), encodedInputs[i]));
    }
  }

  @Test
  public void concurrentStringHashCollisionChainsAndRehashing() throws Exception {
    DexItemFactory factory = new DexItemFactory();
    int chunks = 7;
    int totalColliding = 1 << chunks;
    String[] all = new String[totalColliding];
    byte[][] encodedAll = new byte[totalColliding][];
    int expectedHash = 0;
    for (int mask = 0; mask < totalColliding; mask++) {
      StringBuilder sb = new StringBuilder(1 + chunks * 2 + 1);
      sb.append('L');
      for (int bit = 0; bit < chunks; bit++) {
        sb.append(((mask >> bit) & 1) == 0 ? "Aa" : "BB");
      }
      sb.append(';');
      String value = sb.toString();
      all[mask] = value;
      encodedAll[mask] = DexString.encodeToMutf8(value);
      int byteHash = Arrays.hashCode(encodedAll[mask]);
      int asciiHash = DexString.tryComputeAsciiMutf8Hash(value);
      assertEquals(byteHash, asciiHash);
      assertNotEquals(DexString.NON_ASCII_MUTF8_HASH, asciiHash);
      if (mask == 0) {
        expectedHash = asciiHash;
      } else {
        assertEquals(expectedHash, asciiHash);
      }
    }

    int presentCount = totalColliding / 2;
    String[] present = Arrays.copyOfRange(all, 0, presentCount);
    byte[][] encodedPresent = Arrays.copyOfRange(encodedAll, 0, presentCount);
    String[] absent = Arrays.copyOfRange(all, presentCount, totalColliding);

    int threadCount = 8;
    DexString[][] results = new DexString[threadCount][presentCount];
    runConcurrently(
        threadCount,
        threadIndex -> {
          boolean sameKeyRacers = threadIndex < threadCount / 2;
          int strideOffset =
              sameKeyRacers ? 0 : (threadIndex * (presentCount / threadCount)) % presentCount;
          boolean reverseOrder = !sameKeyRacers && (threadIndex & 1) == 1;
          boolean useEncodedOverload = (threadIndex & 1) == 1;
          for (int step = 0; step < presentCount; step++) {
            int idx =
                reverseOrder
                    ? (presentCount - 1 - ((strideOffset + step) % presentCount))
                    : ((strideOffset + step) % presentCount);
            DexString created =
                useEncodedOverload
                    ? factory.createString(present[idx].length(), encodedPresent[idx])
                    : factory.createString(present[idx]);
            assertNotNull(created);
            assertSame(created, factory.lookupString(present[idx]));
            assertNull(factory.lookupString(absent[idx]));
            results[threadIndex][idx] = created;
          }
        });

    Set<DexString> distinct = new ReferenceOpenHashSet<>();
    for (int i = 0; i < presentCount; i++) {
      DexString canonical = results[0][i];
      assertNotNull(canonical);
      assertTrue(distinct.add(canonical));
      for (int t = 1; t < threadCount; t++) {
        assertSame(canonical, results[t][i]);
      }
      assertSame(canonical, factory.lookupString(present[i]));
      assertNull(factory.lookupString(absent[i]));
    }
  }

  @Test
  public void concurrentTypeCreationNestedArraysRehashingAndGetTypes() throws Exception {
    DexItemFactory factory = new DexItemFactory();
    int threadCount = 8;
    int baseClassCount = 1024;
    String[] prefixes = new String[] {"", "[", "[[", "[[[", "[[[["};
    int depthCount = prefixes.length;
    String[][] descriptors = new String[baseClassCount][depthCount];
    DexString[] absentDescriptors = new DexString[baseClassCount];
    for (int i = 0; i < baseClassCount; i++) {
      String base = "Lpkg/ConcurrentType" + i + ";";
      for (int d = 0; d < depthCount; d++) {
        descriptors[i][d] = prefixes[d] + base;
      }
      absentDescriptors[i] = factory.createString("Lpkg/AbsentConcurrentType" + i + ";");
    }

    Collection<DexType> initialTypesCollection = factory.getTypes();
    Set<DexType> initialTypes = new ReferenceOpenHashSet<>(initialTypesCollection);
    assertEquals(initialTypesCollection.size(), initialTypes.size());
    assertTrue(initialTypes.contains(factory.objectType));
    assertTrue(initialTypes.contains(factory.stringType));
    assertTrue(initialTypes.contains(factory.intType));

    DexType[][][] results = new DexType[threadCount][baseClassCount][depthCount];
    runConcurrently(
        threadCount,
        threadIndex -> {
          boolean sameKeyRacers = threadIndex < threadCount / 2;
          int strideOffset =
              sameKeyRacers ? 0 : (threadIndex * (baseClassCount / threadCount)) % baseClassCount;
          boolean reverseOrder = !sameKeyRacers && (threadIndex & 1) == 1;
          boolean bottomUp = (threadIndex & 1) == 1;
          for (int step = 0; step < baseClassCount; step++) {
            int i =
                reverseOrder
                    ? (baseClassCount - 1 - ((strideOffset + step) % baseClassCount))
                    : ((strideOffset + step) % baseClassCount);
            assertNull(factory.lookupType(absentDescriptors[i]));
            for (int dStep = 0; dStep < depthCount; dStep++) {
              // Even threads insert top-down (4 -> 0) to trigger recursive element creation across
              // stripes; odd threads insert bottom-up (0 -> 4).
              int d = bottomUp ? dStep : (depthCount - 1 - dStep);
              String descriptor = descriptors[i][d];
              DexType type =
                  bottomUp
                      ? factory.createType(factory.createString(descriptor))
                      : factory.createType(descriptor);
              assertNotNull(type);
              assertSame(type, factory.lookupType(type.descriptor));
              results[threadIndex][i][d] = type;
            }
          }
        });

    Set<DexType> distinct = new ReferenceOpenHashSet<>();
    for (int i = 0; i < baseClassCount; i++) {
      for (int d = 0; d < depthCount; d++) {
        DexType canonical = results[0][i][d];
        assertNotNull(canonical);
        assertTrue(distinct.add(canonical));
        for (int t = 1; t < threadCount; t++) {
          assertSame(canonical, results[t][i][d]);
        }
        if (d > 0) {
          assertTrue(canonical.isArrayType());
          assertEquals(d, canonical.getArrayTypeDimensions());
          assertSame(results[0][i][d - 1], canonical.getArrayElementType());
          assertSame(canonical, results[0][i][0].toArrayType(factory, d));
        }
      }
    }

    Collection<DexType> allTypes = factory.getTypes();
    Set<DexType> collected = new ReferenceOpenHashSet<>();
    for (DexType type : allTypes) {
      assertTrue(collected.add(type));
    }
    assertEquals(initialTypes.size() + baseClassCount * depthCount, collected.size());
    assertTrue(collected.containsAll(initialTypes));
    for (int i = 0; i < baseClassCount; i++) {
      assertNull(factory.lookupType(absentDescriptors[i]));
      for (int d = 0; d < depthCount; d++) {
        assertFalse(initialTypes.contains(results[0][i][d]));
        assertTrue(collected.contains(results[0][i][d]));
      }
    }
  }
}
