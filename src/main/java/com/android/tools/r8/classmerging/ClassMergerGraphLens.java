// Copyright (c) 2023, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.classmerging;

import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.classmerging.MergedClasses;
import com.android.tools.r8.graph.lens.NestedGraphLens;
import com.android.tools.r8.utils.internal.collections.BidirectionalManyToManyRepresentativeMap;
import com.android.tools.r8.utils.internal.collections.BidirectionalManyToOneRepresentativeMap;
import java.util.Map;
import java.util.Set;

public abstract class ClassMergerGraphLens extends NestedGraphLens {

  // Maps each class merged away by this lens (in pre-merge type coordinates) to its original
  // SourceFile attribute before removal. OriginalSourceFiles only snapshots surviving classes at
  // write time, and AppView#sourceFileForPrunedTypes only records classes pruned by TreePruner
  // (missing direct removals in class mergers / D8 and not lens-rewritten across passes like
  // Repackaging).
  private final Map<DexType, DexString> sourceFilesForMergedClasses;

  public ClassMergerGraphLens(
      AppView<?> appView,
      BidirectionalManyToOneRepresentativeMap<DexField, DexField> fieldMap,
      Map<DexMethod, DexMethod> methodMap,
      BidirectionalManyToManyRepresentativeMap<DexType, DexType> typeMap,
      BidirectionalManyToManyRepresentativeMap<DexMethod, DexMethod> newMethodSignatures,
      Map<DexType, DexString> sourceFilesForMergedClasses) {
    super(appView, fieldMap, methodMap, typeMap, newMethodSignatures);
    assert sourceFilesForMergedClasses != null;
    this.sourceFilesForMergedClasses = sourceFilesForMergedClasses;
  }

  /** Returns the original SourceFile of a pre-merge source class merged away by this lens. */
  public DexString getSourceFileForMergedClass(DexType mergedClass) {
    return sourceFilesForMergedClasses.get(mergedClass);
  }

  public abstract static class BuilderBase<
      GL extends ClassMergerGraphLens, MC extends MergedClasses> {

    public abstract void commitPendingUpdates();

    public abstract void fixupField(DexField from, DexField to);

    public abstract void fixupMethod(DexMethod from, DexMethod to);

    public abstract Set<DexMethod> getOriginalMethodReferences(DexMethod method);

    public abstract GL build(AppView<?> appView, MC mergedClasses);
  }
}
