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
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexItem;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexProto;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.DexTypeList;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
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

  @Test
  public void protoIdentityAndCanonicalization() {
    DexItemFactory factory1 = new DexItemFactory();
    DexItemFactory factory2 = new DexItemFactory();
    factory1.commitPendingItems();
    assertEquals(0, factory1.getNumberOfUncommittedItems());

    DexProto p1 = factory1.createProto(factory1.voidType, factory1.intType, factory1.stringType);
    DexProto p2 = factory2.createProto(factory2.voidType, factory2.intType, factory2.stringType);
    assertNotEquals(p1, p2);
    assertEquals(System.identityHashCode(p1), p1.hashCode());
    assertSame(p1, factory1.createProto(factory1.voidType, factory1.intType, factory1.stringType));

    // Verify 0-arity canonicalization across all four overloads regardless of creation order.
    ArrayList<DexType> emptyList = new ArrayList<>();
    DexProto zFromSingle = factory1.createProto(factory1.intType);
    assertSame(zFromSingle, factory1.createProto(factory1.intType, DexTypeList.empty()));
    assertSame(zFromSingle, factory1.createProto(factory1.intType, DexType.EMPTY_ARRAY));
    assertSame(zFromSingle, factory1.createProto(factory1.intType, emptyList));

    DexProto zFromTypeList = factory1.createProto(factory1.longType, DexTypeList.empty());
    assertSame(zFromTypeList, factory1.createProto(factory1.longType));
    assertSame(zFromTypeList, factory1.createProto(factory1.longType, DexType.EMPTY_ARRAY));
    assertSame(zFromTypeList, factory1.createProto(factory1.longType, emptyList));

    DexProto zFromArray = factory1.createProto(factory1.floatType, DexType.EMPTY_ARRAY);
    assertSame(zFromArray, factory1.createProto(factory1.floatType));
    assertSame(zFromArray, factory1.createProto(factory1.floatType, DexTypeList.empty()));
    assertSame(zFromArray, factory1.createProto(factory1.floatType, emptyList));

    DexProto zFromList = factory1.createProto(factory1.doubleType, emptyList);
    assertSame(zFromList, factory1.createProto(factory1.doubleType));
    assertSame(zFromList, factory1.createProto(factory1.doubleType, DexTypeList.empty()));
    assertSame(zFromList, factory1.createProto(factory1.doubleType, DexType.EMPTY_ARRAY));

    assertNotEquals(zFromSingle, zFromTypeList);

    // Verify cross-overload hash and equality agreement for 1-, 2-, and 5-arity protos in all
    // creation orders (ArrayList -> array -> DexTypeList, array -> ArrayList -> DexTypeList,
    // DexTypeList -> array -> ArrayList). Clone arrays when constructing DexTypeLists so
    // Arrays.equals compares elements rather than short-circuiting on array identity.
    DexType[] arity1Arr = new DexType[] {factory1.createType("Lpkg/ParamA;")};
    ArrayList<DexType> arity1List = new ArrayList<>(Arrays.asList(arity1Arr));
    DexTypeList arity1TypeList = new DexTypeList(arity1Arr.clone());
    DexProto a1 = factory1.createProto(factory1.voidType, arity1List);
    arity1List.set(0, factory1.intType);
    arity1List.clear();
    assertEquals(1, a1.parameters.size());
    assertSame(arity1Arr[0], a1.parameters.get(0));
    assertSame(a1, factory1.createProto(factory1.voidType, arity1Arr));
    assertSame(a1, factory1.createProto(factory1.voidType, arity1TypeList));

    DexType[] arity2Arr =
        new DexType[] {factory1.createType("Lpkg/ParamB;"), factory1.createType("Lpkg/ParamC;")};
    ArrayList<DexType> arity2List = new ArrayList<>(Arrays.asList(arity2Arr));
    DexTypeList arity2TypeList = new DexTypeList(arity2Arr.clone());
    DexProto a2 = factory1.createProto(factory1.booleanType, arity2Arr);
    assertSame(a2, factory1.createProto(factory1.booleanType, arity2List));
    assertSame(a2, factory1.createProto(factory1.booleanType, arity2TypeList));

    DexType[] arity5Arr =
        new DexType[] {
          factory1.intType,
          factory1.stringType,
          factory1.objectType,
          factory1.createType("Lpkg/ParamD;"),
          factory1.createType("[Lpkg/ParamE;")
        };
    ArrayList<DexType> arity5List = new ArrayList<>(Arrays.asList(arity5Arr));
    DexTypeList arity5TypeList = new DexTypeList(arity5Arr.clone());
    DexProto a5 = factory1.createProto(factory1.stringType, arity5TypeList);
    assertSame(arity5TypeList, a5.parameters);
    assertSame(a5, factory1.createProto(factory1.stringType, arity5Arr));
    assertSame(a5, factory1.createProto(factory1.stringType, arity5List));

    // Verify distinct return type, reordered parameters, or differing arity produce distinct
    // instances.
    assertNotEquals(a2, factory1.createProto(factory1.voidType, arity2Arr));
    assertNotEquals(a2, factory1.createProto(factory1.booleanType, arity2Arr[1], arity2Arr[0]));
    assertNotEquals(a1, factory1.createProto(factory1.voidType, arity1Arr[0], arity1Arr[0]));

    // Protos are visible immediately without pending-to-committed migration.
    assertEquals(0, factory1.getNumberOfUncommittedItems());
    factory1.commitPendingItems();
    assertEquals(0, factory1.getNumberOfUncommittedItems());
    assertSame(p1, factory1.createProto(factory1.voidType, factory1.intType, factory1.stringType));
    assertSame(zFromSingle, factory1.createProto(factory1.intType, DexTypeList.empty()));
    assertSame(a1, factory1.createProto(factory1.voidType, arity1Arr));
    assertSame(a2, factory1.createProto(factory1.booleanType, arity2List));
    assertSame(a5, factory1.createProto(factory1.stringType, arity5TypeList));
  }

  private static int expectedProtoHash(DexType returnType, DexType[] parameters) {
    return returnType.hashCode() * 7 + Arrays.hashCode(parameters) * 13;
  }

  private static void assertCollidingProtosDistinct(
      DexItemFactory factory, DexType r1, DexType[] params1, DexType r2, DexType[] params2) {
    assertEquals(expectedProtoHash(r1, params1), expectedProtoHash(r2, params2));
    ArrayList<DexType> list1 = new ArrayList<>(Arrays.asList(params1));
    ArrayList<DexType> list2 = new ArrayList<>(Arrays.asList(params2));
    DexTypeList typeList1 = DexTypeList.create(params1.clone());
    DexTypeList typeList2 = DexTypeList.create(params2.clone());

    DexProto p1 = factory.createProto(r1, typeList1);
    DexProto p2 = factory.createProto(r2, list2);
    assertNotEquals(p1, p2);

    assertSame(p1, factory.createProto(r1, params1));
    assertSame(p1, factory.createProto(r1, list1));
    assertSame(p1, factory.createProto(r1, typeList1));
    assertSame(p2, factory.createProto(r2, params2));
    assertSame(p2, factory.createProto(r2, list2));
    assertSame(p2, factory.createProto(r2, typeList2));
  }

  @Test
  public void protoHashCollisions() {
    DexItemFactory factory = new DexItemFactory();
    int poolSize = 1024;
    DexType[] typePool = new DexType[poolSize];
    for (int i = 0; i < poolSize; i++) {
      typePool[i] = factory.createType("Lpkg/ProtoCollisionType" + i + ";");
    }
    DexType returnType1 = typePool[0];
    DexType returnType2 = typePool[1];

    // Find an exact 32-bit hash collision for Case 1 (same return type, same arity, differing
    // parameters) and build a lookup map for Case 2 (differing arity) and Case 3 (differing
    // return types).
    int arity2Half = 512;
    Int2IntOpenHashMap arity2ByHashForR1 = new Int2IntOpenHashMap(arity2Half * arity2Half);
    arity2ByHashForR1.defaultReturnValue(-1);
    int c1a1 = -1;
    int c1b1 = -1;
    int c1a2 = -1;
    int c1b2 = -1;
    for (int a = 0;
        a < poolSize && (c1a1 < 0 || arity2ByHashForR1.size() < arity2Half * arity2Half);
        a++) {
      int aPart = 31 * (31 + typePool[a].hashCode());
      for (int b = 0; b < poolSize; b++) {
        int fullHash = returnType1.hashCode() * 7 + (aPart + typePool[b].hashCode()) * 13;
        int packed = (a << 10) | b;
        int prev = arity2ByHashForR1.putIfAbsent(fullHash, packed);
        if (prev >= 0 && c1a1 < 0) {
          c1a1 = prev >>> 10;
          c1b1 = prev & (poolSize - 1);
          c1a2 = a;
          c1b2 = b;
        }
        if (c1a1 >= 0 && a >= arity2Half) {
          break;
        }
      }
      if (c1a1 >= 0 && a >= arity2Half) {
        break;
      }
    }
    assertTrue(c1a1 >= 0);

    // Case 2: same returnType1, differing arity (2 vs 3).
    int c2a1 = -1;
    int c2b1 = -1;
    int c2a2 = -1;
    int c2b2 = -1;
    int c2c2 = -1;
    for (int a = 0; a < poolSize && c2a1 < 0; a++) {
      int aPart = 31 * (31 + typePool[a].hashCode());
      for (int b = 0; b < poolSize && c2a1 < 0; b++) {
        int abPart = 31 * (aPart + typePool[b].hashCode());
        for (int c = 0; c < poolSize; c++) {
          int fullHash3 = returnType1.hashCode() * 7 + (abPart + typePool[c].hashCode()) * 13;
          int prev = arity2ByHashForR1.get(fullHash3);
          if (prev >= 0) {
            c2a1 = prev >>> 10;
            c2b1 = prev & (poolSize - 1);
            c2a2 = a;
            c2b2 = b;
            c2c2 = c;
            break;
          }
        }
      }
    }
    assertTrue(c2a1 >= 0);

    // Case 3: differing return types (returnType1 vs returnType2), same arity (2).
    int c3a1 = -1;
    int c3b1 = -1;
    int c3a2 = -1;
    int c3b2 = -1;
    for (int a = 0; a < poolSize && c3a1 < 0; a++) {
      int aPart = 31 * (31 + typePool[a].hashCode());
      for (int b = 0; b < poolSize; b++) {
        int fullHashR2 = returnType2.hashCode() * 7 + (aPart + typePool[b].hashCode()) * 13;
        int prev = arity2ByHashForR1.get(fullHashR2);
        if (prev >= 0) {
          c3a1 = prev >>> 10;
          c3b1 = prev & (poolSize - 1);
          c3a2 = a;
          c3b2 = b;
          break;
        }
      }
    }
    assertTrue(c3a1 >= 0);

    assertCollidingProtosDistinct(
        factory,
        returnType1,
        new DexType[] {typePool[c1a1], typePool[c1b1]},
        returnType1,
        new DexType[] {typePool[c1a2], typePool[c1b2]});
    assertCollidingProtosDistinct(
        factory,
        returnType1,
        new DexType[] {typePool[c2a1], typePool[c2b1]},
        returnType1,
        new DexType[] {typePool[c2a2], typePool[c2b2], typePool[c2c2]});
    assertCollidingProtosDistinct(
        factory,
        returnType1,
        new DexType[] {typePool[c3a1], typePool[c3b1]},
        returnType2,
        new DexType[] {typePool[c3a2], typePool[c3b2]});
  }

  @Test
  public void concurrentProtoCreationAndRehashing() throws Exception {
    DexItemFactory factory = new DexItemFactory();
    int threadCount = 8;
    int poolSize = 64;
    DexType[] typePool = new DexType[poolSize];
    for (int i = 0; i < poolSize; i++) {
      typePool[i] = factory.createType("Lpkg/ProtoPoolType" + i + ";");
    }

    // Create 4,096 distinct protos (> 64 * 12) across 0-, 1-, 2-, 3-, and 5-arity signatures to
    // trigger per-stripe rehashing across all 64 stripes.
    int protoCount = 4096;
    DexType[] returnTypes = new DexType[protoCount];
    DexType[][] arrayParams = new DexType[protoCount][];
    List<ArrayList<DexType>> listParams = new ArrayList<>(protoCount);
    DexTypeList[] typeListParams = new DexTypeList[protoCount];
    int[] nonZeroArities = new int[] {1, 2, 3, 5};
    for (int i = 0; i < protoCount; i++) {
      int hi = i / poolSize;
      returnTypes[i] = typePool[i % poolSize];
      int arity = hi == 0 ? 0 : nonZeroArities[hi % nonZeroArities.length];
      DexType[] params = new DexType[arity];
      if (arity > 0) {
        // (i % poolSize, i / poolSize) is a bijection on 0..4095, guaranteeing uniqueness across
        // returnTypes[i] and params[0] even before considering remaining parameters.
        params[0] = typePool[hi];
        for (int j = 1; j < arity; j++) {
          params[j] = typePool[(i + j * 17) % poolSize];
        }
      }
      arrayParams[i] = params;
      listParams.add(new ArrayList<>(Arrays.asList(params)));
      typeListParams[i] = DexTypeList.create(params.clone());
    }

    DexProto[][] results = new DexProto[threadCount][protoCount];
    runConcurrently(
        threadCount,
        threadIndex -> {
          boolean sameKeyRacers = threadIndex < threadCount / 2;
          int strideOffset =
              sameKeyRacers ? 0 : (threadIndex * (protoCount / threadCount)) % protoCount;
          boolean reverse = !sameKeyRacers && (threadIndex & 1) == 1;
          int overloadKind = threadIndex % 4;
          for (int step = 0; step < protoCount; step++) {
            int idx =
                reverse
                    ? (protoCount - 1 - ((strideOffset + step) % protoCount))
                    : ((strideOffset + step) % protoCount);
            DexProto created;
            if (overloadKind == 0) {
              created = factory.createProto(returnTypes[idx], arrayParams[idx]);
            } else if (overloadKind == 1) {
              created = factory.createProto(returnTypes[idx], listParams.get(idx));
            } else if (overloadKind == 2) {
              created = factory.createProto(returnTypes[idx], typeListParams[idx]);
            } else {
              created =
                  arrayParams[idx].length == 0
                      ? factory.createProto(returnTypes[idx])
                      : factory.createProto(returnTypes[idx], arrayParams[idx]);
            }
            assertNotNull(created);
            results[threadIndex][idx] = created;
          }
        });

    Set<DexProto> distinct = new ReferenceOpenHashSet<>();
    for (int i = 0; i < protoCount; i++) {
      DexProto canonical = results[0][i];
      assertNotNull(canonical);
      assertTrue(distinct.add(canonical));
      for (int t = 1; t < threadCount; t++) {
        assertSame(canonical, results[t][i]);
      }
      assertSame(canonical, factory.createProto(returnTypes[i], arrayParams[i]));
      assertSame(canonical, factory.createProto(returnTypes[i], listParams.get(i)));
      assertSame(canonical, factory.createProto(returnTypes[i], typeListParams[i]));
      if (arrayParams[i].length == 0) {
        assertSame(canonical, factory.createProto(returnTypes[i]));
      }
    }
  }

  @Test
  public void fieldAndMethodIdentityAndCanonicalization() {
    DexItemFactory factory1 = new DexItemFactory();
    DexItemFactory factory2 = new DexItemFactory();

    DexType holder1 = factory1.createType("Lpkg/Holder;");
    DexType holder2 = factory2.createType("Lpkg/Holder;");
    DexType otherHolder1 = factory1.createType("Lpkg/OtherHolder;");
    DexString fieldName1 = factory1.createString("myField");
    DexString fieldName2 = factory2.createString("myField");
    DexString otherFieldName1 = factory1.createString("otherField");

    DexField f1 = factory1.createField(holder1, factory1.intType, fieldName1);
    DexField f2 = factory2.createField(holder2, factory2.intType, fieldName2);
    assertNotEquals(f1, f2);
    assertEquals(System.identityHashCode(f1), f1.hashCode());
    assertSame(f1, factory1.createField(holder1, factory1.intType, "myField"));
    assertSame(f1, factory1.createField(holder1, factory1.intType, fieldName1));
    assertNotEquals(f1, factory1.createField(otherHolder1, factory1.intType, fieldName1));
    assertNotEquals(f1, factory1.createField(holder1, factory1.longType, fieldName1));
    assertNotEquals(f1, factory1.createField(holder1, factory1.intType, otherFieldName1));

    DexProto proto1 = factory1.createProto(factory1.voidType, factory1.intType);
    DexProto proto2 = factory2.createProto(factory2.voidType, factory2.intType);
    DexProto otherProto1 = factory1.createProto(factory1.intType);
    DexString methodName1 = factory1.createString("myMethod");
    DexString methodName2 = factory2.createString("myMethod");
    DexString otherMethodName1 = factory1.createString("otherMethod");

    DexMethod m1 = factory1.createMethod(holder1, proto1, methodName1);
    DexMethod m2 = factory2.createMethod(holder2, proto2, methodName2);
    assertNotEquals(m1, m2);
    assertEquals(System.identityHashCode(m1), m1.hashCode());
    assertSame(m1, factory1.createMethod(holder1, proto1, "myMethod"));
    assertSame(m1, factory1.createMethod(holder1, proto1, methodName1));
    assertNotEquals(m1, factory1.createMethod(otherHolder1, proto1, methodName1));
    assertNotEquals(m1, factory1.createMethod(holder1, otherProto1, methodName1));
    assertNotEquals(m1, factory1.createMethod(holder1, proto1, otherMethodName1));
  }

  @Test
  public void concurrentFieldAndMethodCreationAndRehashing() throws Exception {
    DexItemFactory factory = new DexItemFactory();
    int threadCount = 8;
    int poolSize = 64;
    DexType[] holders = new DexType[poolSize];
    DexType[] types = new DexType[poolSize];
    DexProto[] protos = new DexProto[poolSize];
    String[] stringNames = new String[poolSize];
    DexString[] dexNames = new DexString[poolSize];
    for (int i = 0; i < poolSize; i++) {
      holders[i] = factory.createType("Lpkg/MemberHolder" + i + ";");
      types[i] = factory.createType("Lpkg/MemberType" + i + ";");
      protos[i] = factory.createProto(factory.voidType, types[i]);
      stringNames[i] = "member" + i;
      dexNames[i] = factory.createString(stringNames[i]);
    }

    int count = poolSize * poolSize;
    DexField[][] fieldResults = new DexField[threadCount][count];
    DexMethod[][] methodResults = new DexMethod[threadCount][count];
    runConcurrently(
        threadCount,
        threadIndex -> {
          boolean sameKeyRacers = threadIndex < threadCount / 2;
          int strideOffset = sameKeyRacers ? 0 : (threadIndex * (count / threadCount)) % count;
          boolean reverseOrder = !sameKeyRacers && (threadIndex & 1) == 1;
          boolean useStringOverload = (threadIndex & 1) == 1;
          for (int step = 0; step < count; step++) {
            int idx =
                reverseOrder
                    ? (count - 1 - ((strideOffset + step) % count))
                    : ((strideOffset + step) % count);
            int lo = idx % poolSize;
            int hi = idx / poolSize;
            int nameIdx = (lo + hi) % poolSize;
            DexField field =
                useStringOverload
                    ? factory.createField(holders[lo], types[hi], stringNames[nameIdx])
                    : factory.createField(holders[lo], types[hi], dexNames[nameIdx]);
            DexMethod method =
                useStringOverload
                    ? factory.createMethod(holders[lo], protos[hi], stringNames[nameIdx])
                    : factory.createMethod(holders[lo], protos[hi], dexNames[nameIdx]);
            assertNotNull(field);
            assertNotNull(method);
            fieldResults[threadIndex][idx] = field;
            methodResults[threadIndex][idx] = method;
          }
        });

    Set<DexField> distinctFields = new ReferenceOpenHashSet<>();
    Set<DexMethod> distinctMethods = new ReferenceOpenHashSet<>();
    for (int idx = 0; idx < count; idx++) {
      int lo = idx % poolSize;
      int hi = idx / poolSize;
      int nameIdx = (lo + hi) % poolSize;
      DexField canonicalField = fieldResults[0][idx];
      DexMethod canonicalMethod = methodResults[0][idx];
      assertNotNull(canonicalField);
      assertNotNull(canonicalMethod);
      assertTrue(distinctFields.add(canonicalField));
      assertTrue(distinctMethods.add(canonicalMethod));
      for (int t = 1; t < threadCount; t++) {
        assertSame(canonicalField, fieldResults[t][idx]);
        assertSame(canonicalMethod, methodResults[t][idx]);
      }
      assertSame(canonicalField, factory.createField(holders[lo], types[hi], dexNames[nameIdx]));
      assertSame(canonicalField, factory.createField(holders[lo], types[hi], stringNames[nameIdx]));
      assertSame(canonicalMethod, factory.createMethod(holders[lo], protos[hi], dexNames[nameIdx]));
      assertSame(
          canonicalMethod, factory.createMethod(holders[lo], protos[hi], stringNames[nameIdx]));
    }
  }
}
