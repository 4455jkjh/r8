// Copyright (c) 2016, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.graph;

import static com.android.tools.r8.graph.DexProgramClass.asProgramClassOrNull;

import com.android.tools.r8.dex.Constants;
import com.android.tools.r8.dex.VirtualFile;
import com.android.tools.r8.errors.CompilationError;
import com.android.tools.r8.graph.lens.GraphLens;
import com.android.tools.r8.ir.conversion.LensCodeRewriterUtils;
import com.android.tools.r8.naming.NamingLens;
import com.android.tools.r8.profile.startup.profile.StartupProfile;
import com.android.tools.r8.utils.structural.CompareToVisitor;
import com.android.tools.r8.utils.structural.CompareToVisitorWithTypeTable;
import com.android.tools.r8.utils.structural.StructuralItem;
import com.android.tools.r8.utils.timing.Timing;
import it.unimi.dsi.fastutil.ints.IntArrays;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

public class ObjectToOffsetMapping implements StringOffsetProvider {

  private static final int NOT_FOUND = -1;

  private final int lazyDexStringsCount;
  private final AppView<?> appView;
  private final GraphLens graphLens;
  private final NamingLens namingLens;
  private final LensCodeRewriterUtils lensCodeRewriter;
  private final Map<String, DexString> shortyCache;

  private final DexProgramClass[] classes;
  // Sorted lists paired with identity open-hash offset maps (avoids doubly-linked link arrays).
  private final OffsetTable<DexProto> protos;
  private final OffsetTable<DexType> types;
  private final OffsetTable<DexMethod> methods;
  private final OffsetTable<DexField> fields;
  // Non-final to support (order consistent) reindexing in case of lazy computed strings.
  private OffsetTable<DexString> strings;
  private final OffsetTable<DexCallSite> callSites;
  private final OffsetTable<DexMethodHandle> methodHandles;

  private final CompareToVisitor compareToVisitor;

  public ObjectToOffsetMapping(
      AppView<?> appView,
      ObjectToOffsetMapping sharedMapping,
      LensCodeRewriterUtils lensCodeRewriter,
      Set<DexProgramClass> classes,
      Collection<DexProto> protos,
      Collection<DexType> types,
      Collection<DexMethod> methods,
      Collection<DexField> fields,
      Collection<DexString> strings,
      Collection<DexCallSite> callSites,
      Collection<DexMethodHandle> methodHandles,
      int lazyDexStringsCount,
      Map<String, DexString> shortyCache,
      StartupProfile startupProfile,
      Timing timing) {
    assert appView != null;
    assert classes != null;
    assert protos != null;
    assert types != null;
    assert methods != null;
    assert fields != null;
    assert strings != null;
    assert callSites != null;
    assert methodHandles != null;
    assert lazyDexStringsCount >= 0;
    this.lazyDexStringsCount = lazyDexStringsCount;
    this.appView = appView;
    this.graphLens = appView.graphLens();
    this.namingLens = appView.getNamingLens();
    this.lensCodeRewriter = lensCodeRewriter;
    this.shortyCache = shortyCache;
    timing.begin("Sort strings");
    if (sharedMapping == null) {
      this.strings =
          sortItems(
              strings,
              DexString::compareTo,
              /* maxEntries= */ Integer.MAX_VALUE - lazyDexStringsCount);
    } else {
      this.strings = sharedMapping.strings;
    }
    timing.end();
    timing.begin("Sort types");
    this.types =
        sortByIntKeys(
            types,
            VirtualFile.getMaxNumberOfTypes(appView.options()),
            t -> getOffsetFor(namingLens.lookupDescriptor(t)));
    CompareToVisitor visitor =
        new CompareToVisitorWithTypeTable(
            namingLens, this.strings.offsets::getInt, this.types.offsets::getInt);
    timing.end();
    timing.begin("Sort classes");
    this.classes =
        appView.testing().enableLegacyClassDefOrdering
            ? sortClassesLegacy(classes, visitor)
            : sortClasses(classes, startupProfile, visitor);
    timing.end();
    timing.begin("Sort protos");
    this.protos = sortItems(protos, compare(visitor), VirtualFile.MAX_ENTRIES);
    timing.end();
    timing.begin("Sort methods");
    // Comparing proto offsets matches visitor order because protos was already sorted by visitor
    // and canonicalized DexProtos have a strict total order under this type table.
    this.methods =
        sortByIntKeys(
            methods,
            VirtualFile.MAX_ENTRIES,
            m -> getOffsetFor(m.holder),
            m -> getOffsetFor(namingLens.lookupName(m)),
            m -> getOffsetFor(m.proto));
    timing.end();
    timing.begin("Sort fields");
    this.fields =
        sortByIntKeys(
            fields,
            VirtualFile.getMaxNumberOfFields(appView.options()),
            f -> getOffsetFor(f.holder),
            f -> getOffsetFor(namingLens.lookupName(f)),
            f -> getOffsetFor(f.type));
    timing.end();
    timing.begin("Sort call-sites");
    this.callSites = sortItems(callSites, compare(visitor), VirtualFile.MAX_ENTRIES);
    timing.end();
    timing.begin("Sort method handles");
    this.methodHandles = sortItems(methodHandles, compare(visitor), VirtualFile.MAX_ENTRIES);
    timing.end();

    ObjectToOffsetMapping mapping = this;
    compareToVisitor =
        new CompareToVisitorWithTypeTable(
            namingLens, this.strings.offsets::getInt, this.types.offsets::getInt) {

          @Override
          public int visitDexField(DexField field1, DexField field2) {
            return Integer.compare(
                mapping.fields.offsets.getInt(field1), mapping.fields.offsets.getInt(field2));
          }

          @Override
          public int visitDexMethod(DexMethod method1, DexMethod method2) {
            return Integer.compare(
                mapping.methods.offsets.getInt(method1), mapping.methods.offsets.getInt(method2));
          }
        };
  }

  public void computeAndReindexForLazyDexStrings(List<DexString> forcedStrings) {
    assert lazyDexStringsCount == forcedStrings.size();
    if (forcedStrings.isEmpty()) {
      return;
    }
    // Copy instead of mutating strings.offsets in place so OffsetTable.EMPTY and tables shared
    // across container DEX sections are not mutated.
    List<DexString> updated = new ArrayList<>(strings.size() + forcedStrings.size());
    updated.addAll(strings.getItems());
    Set<DexString> added = new ReferenceOpenHashSet<>(forcedStrings.size());
    for (DexString forcedString : forcedStrings) {
      if (forcedString != null && !strings.contains(forcedString) && added.add(forcedString)) {
        updated.add(forcedString);
      }
    }
    updated.sort(DexString::compareTo);
    this.strings = OffsetTable.fromSorted(updated, /* maxEntries= */ Integer.MAX_VALUE);
  }

  public CompareToVisitor getCompareToVisitor() {
    return compareToVisitor;
  }

  private <T extends StructuralItem<T>> Comparator<T> compare(CompareToVisitor visitor) {
    return (a, b) -> a.acceptCompareTo(b, visitor);
  }

  private static <T extends DexItem> OffsetTable<T> sortItems(
      Collection<T> items, Comparator<T> comparator, int maxEntries) {
    if (items.isEmpty()) {
      return OffsetTable.empty();
    }
    List<T> sorted = new ArrayList<>(items);
    sorted.sort(comparator);
    return OffsetTable.fromSorted(sorted, maxEntries);
  }

  @SafeVarargs
  private static <T extends DexItem> OffsetTable<T> sortByIntKeys(
      Collection<T> items, int maxEntries, ToIntFunction<T>... keyExtractors) {
    if (items.isEmpty()) {
      return OffsetTable.empty();
    }
    List<T> raw = new ArrayList<>(items);
    int n = raw.size();
    if (n == 1) {
      return OffsetTable.fromSorted(raw, maxEntries);
    }
    // Precompute offset keys once per item to avoid repeated hash lookups during sorting. Append
    // original indices as the final key so radixSort stays stable and permutes them in lockstep.
    int[][] keys = new int[keyExtractors.length + 1][n];
    int[] order = keys[keyExtractors.length];
    for (int i = 0; i < n; i++) {
      T item = raw.get(i);
      for (int k = 0; k < keyExtractors.length; k++) {
        keys[k][i] = keyExtractors[k].applyAsInt(item);
      }
      order[i] = i;
    }
    IntArrays.radixSort(keys);
    List<T> sorted = new ArrayList<>(n);
    for (int i = 0; i < n; i++) {
      sorted.add(raw.get(order[i]));
    }
    return OffsetTable.fromSorted(sorted, maxEntries);
  }

  /** Sorted item list paired with its identity-based offset map; not mutated after creation. */
  private static final class OffsetTable<T extends DexItem> {
    private static final OffsetTable<?> EMPTY = createEmpty();

    private final List<T> items;
    private final Reference2IntOpenHashMap<T> offsets;

    private OffsetTable(List<T> items, Reference2IntOpenHashMap<T> offsets) {
      this.items = items;
      this.offsets = offsets;
    }

    private static OffsetTable<DexItem> createEmpty() {
      Reference2IntOpenHashMap<DexItem> offsets = new Reference2IntOpenHashMap<>(/* expected= */ 0);
      offsets.defaultReturnValue(NOT_FOUND);
      return new OffsetTable<>(Collections.emptyList(), offsets);
    }

    @SuppressWarnings("unchecked")
    static <T extends DexItem> OffsetTable<T> empty() {
      return (OffsetTable<T>) EMPTY;
    }

    static <T extends DexItem> OffsetTable<T> fromSorted(List<T> sorted, int maxEntries) {
      assert maxEntries >= 0;
      if (sorted.isEmpty()) {
        return empty();
      }
      if (sorted.size() > maxEntries) {
        throw new CompilationError("Index overflow for " + sorted.get(maxEntries).getClass());
      }
      Reference2IntOpenHashMap<T> offsets = new Reference2IntOpenHashMap<>(sorted.size());
      offsets.defaultReturnValue(NOT_FOUND);
      for (int i = 0; i < sorted.size(); i++) {
        offsets.put(sorted.get(i), i);
      }
      return new OffsetTable<>(sorted, offsets);
    }

    List<T> getItems() {
      return items;
    }

    int size() {
      return items.size();
    }

    boolean contains(T item) {
      return offsets.containsKey(item);
    }

    int getOffset(T item) {
      int index = offsets.getInt(item);
      assert index != NOT_FOUND : "Missing dependency: " + item;
      return index;
    }
  }

  /**
   * Here, 'depth' of a program class is an integer one bigger then the maximum depth of its
   * superclass and implemented interfaces. The depth of classes without any or without known
   * superclasses and interfaces is 1.
   */
  private static class ProgramClassDepthsMemoized {

    private static final int UNKNOWN_DEPTH = -1;

    private final AppInfo appInfo;
    private final Reference2IntMap<DexProgramClass> depthOfClasses =
        new Reference2IntOpenHashMap<>();

    ProgramClassDepthsMemoized(AppInfo appInfo) {
      this.appInfo = appInfo;
      depthOfClasses.defaultReturnValue(UNKNOWN_DEPTH);
    }

    int getDepth(DexProgramClass programClass) {
      int depth = depthOfClasses.getInt(programClass);

      // TODO(b/65536002): use "computeIntIfAbsent" after upgrading to fastutils 8.x.
      if (depth == UNKNOWN_DEPTH) {
        // Emulating the algorithm of com.android.dx.merge.SortableType.tryAssignDepth().
        DexType superType = programClass.superType;
        int maxDepth;
        if (superType == null) {
          maxDepth = 0;
        } else {
          maxDepth = 1;
          DexProgramClass superClass = appInfo.programDefinitionFor(superType, programClass);
          if (superClass != null) {
            maxDepth = getDepth(superClass);
          }
        }
        for (DexType inf : programClass.interfaces.values) {
          DexProgramClass infClass = appInfo.programDefinitionFor(inf, programClass);
          maxDepth = Math.max(maxDepth, infClass == null ? 1 : getDepth(infClass));
        }
        depth = maxDepth + 1;
        depthOfClasses.put(programClass, depth);
      }

      return depth;
    }
  }

  private DexProgramClass[] sortClassesLegacy(
      Set<DexProgramClass> classes, CompareToVisitor visitor) {
    // Collect classes in subtyping order, based on a sorted list of classes to start with.
    ProgramClassDepthsMemoized classDepths = new ProgramClassDepthsMemoized(appView.appInfo());
    DexProgramClass[] sortedClasses = classes.toArray(DexProgramClass.EMPTY_ARRAY);
    Arrays.sort(
        sortedClasses,
        (x, y) -> {
          int dx = classDepths.getDepth(x);
          int dy = classDepths.getDepth(y);
          return dx != dy ? dx - dy : visitor.visitDexType(x.type, y.type);
        });
    return sortedClasses;
  }

  private DexProgramClass[] sortClasses(
      Set<DexProgramClass> classes, StartupProfile startupProfile, CompareToVisitor visitor) {
    // First sort the classes using the startup profile.
    LinkedHashSet<DexProgramClass> sortedClasses = new LinkedHashSet<>(classes.size());
    addClassesFromStartupProfile(classes, sortedClasses, startupProfile);
    addRemainingClassesInSortedOrder(classes, sortedClasses, visitor);
    assert classes.size() == sortedClasses.size();
    return sortedClasses.toArray(DexProgramClass.EMPTY_ARRAY);
  }

  @SuppressWarnings("NonApiType")
  private void addClassesFromStartupProfile(
      Set<DexProgramClass> classes,
      LinkedHashSet<DexProgramClass> sortedClasses,
      StartupProfile startupProfile) {
    startupProfile.forEachRule(
        rule -> {
          DexType type = rule.getReference().getContextType().getBaseType();
          if (type.isPrimitiveType()) {
            assert false;
            return;
          }
          assert type.isClassType();
          DexProgramClass clazz = asProgramClassOrNull(appView.definitionFor(type));
          if (clazz == null || !classes.contains(clazz)) {
            return;
          }
          addClassAfterParentClasses(classes, sortedClasses, clazz);
        });
  }

  @SuppressWarnings("NonApiType")
  private void addRemainingClassesInSortedOrder(
      Set<DexProgramClass> classes,
      LinkedHashSet<DexProgramClass> sortedClasses,
      CompareToVisitor visitor) {
    List<DexProgramClass> remainingClasses = new ArrayList<>(classes.size() - sortedClasses.size());
    for (DexProgramClass clazz : classes) {
      if (!sortedClasses.contains(clazz)) {
        remainingClasses.add(clazz);
      }
    }
    remainingClasses.sort((x, y) -> visitor.visitDexType(x.getType(), y.getType()));
    remainingClasses.forEach(clazz -> addClassAfterParentClasses(classes, sortedClasses, clazz));
  }

  @SuppressWarnings("NonApiType")
  private void addClassAfterParentClasses(
      Set<DexProgramClass> classes,
      LinkedHashSet<DexProgramClass> sortedClasses,
      DexProgramClass clazz) {
    if (sortedClasses.contains(clazz)) {
      return;
    }
    // Add the superclass and all implemented interfaces first, as this is required by the dex
    // format.
    clazz.forEachImmediateSuperClassMatching(
        appView,
        (supertype, superclass) ->
            superclass != null
                && superclass.isProgramClass()
                && classes.contains(superclass.asProgramClass()),
        (supertype, superclass) ->
            addClassAfterParentClasses(classes, sortedClasses, superclass.asProgramClass()));
    sortedClasses.add(clazz);
  }

  public DexItemFactory dexItemFactory() {
    return appView.dexItemFactory();
  }

  public GraphLens getGraphLens() {
    return graphLens;
  }

  public NamingLens getNamingLens() {
    return namingLens;
  }

  public LensCodeRewriterUtils getLensCodeRewriter() {
    return lensCodeRewriter;
  }

  public Collection<DexMethod> getMethods() {
    return methods.getItems();
  }

  public DexProgramClass[] getClasses() {
    return classes;
  }

  public Collection<DexType> getTypes() {
    return types.getItems();
  }

  public Collection<DexProto> getProtos() {
    return protos.getItems();
  }

  public Collection<DexField> getFields() {
    return fields.getItems();
  }

  public Collection<DexString> getStrings() {
    return strings.getItems();
  }

  public Collection<DexCallSite> getCallSites() {
    return callSites.getItems();
  }

  public Collection<DexMethodHandle> getMethodHandles() {
    return methodHandles.getItems();
  }

  public DexString getShorty(DexProto proto) {
    String shorty = proto.createShortyString();
    return shortyCache.computeIfAbsent(shorty, appView.dexItemFactory()::createString);
  }

  @Override
  public boolean hasJumboStrings() {
    return strings.size() + lazyDexStringsCount > Constants.U16BIT_MAX;
  }

  @Override
  public int getLazyDexStringsCount() {
    return lazyDexStringsCount;
  }

  public int getOffsetFor(DexProto proto) {
    return protos.getOffset(proto);
  }

  public int getOffsetFor(DexField field) {
    return fields.getOffset(field);
  }

  public int getOffsetFor(DexMethod method) {
    return methods.getOffset(method);
  }

  @Override
  public int getOffsetFor(DexString string) {
    return strings.getOffset(string);
  }

  public int getOffsetFor(DexType type) {
    return types.getOffset(type);
  }

  public int getOffsetFor(DexCallSite callSite) {
    return callSites.getOffset(callSite);
  }

  public int getOffsetFor(DexMethodHandle methodHandle) {
    return methodHandles.getOffset(methodHandle);
  }
}
