// Copyright (c) 2023, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.desugar.desugaredlibrary.lint;

import com.android.tools.r8.graph.DexClass;
import com.android.tools.r8.graph.DexEncodedField;
import com.android.tools.r8.graph.DexEncodedMethod;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.internal.TriConsumer;
import com.android.tools.r8.utils.internal.collections.Pair;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSortedMap;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * A SupportedClasses describes what classes desugared library supports. On top of the specification
 * flags, supportedClasses describes in detail which member is supported and the edge cases. For
 * example, it details if a member is not supported at a given min-api level, or if a supported
 * member is absent from the latest android.jar.
 */
public class SupportedClasses {
  private final Map<DexType, SupportedClass> supportedClasses;
  private final List<DexMethod> extraMethods;
  private final List<DexField> extraFields;

  SupportedClasses(
      Map<DexType, SupportedClass> supportedClasses,
      List<DexMethod> extraMethods,
      List<DexField> extraFields) {
    this.supportedClasses = supportedClasses;
    this.extraMethods = extraMethods;
    this.extraFields = extraFields;
  }

  public void forEachClass(Consumer<SupportedClass> consumer) {
    supportedClasses.values().forEach(consumer);
  }

  public List<DexMethod> getExtraMethods() {
    return extraMethods;
  }

  public List<DexField> getExtraFields() {
    return extraFields;
  }

  public static class SupportedClass {

    private final DexClass clazz;
    private final ClassAnnotation classAnnotation;
    // We need the encoded version to be able to access the flags and infer parameter names from
    // the debug info. However, we analyze multiple applications and the encoded versions are not
    // unique, but the keys are.
    private final SortedMap<DexMethod, DexEncodedMethod> supportedMethods;
    private final SortedMap<DexField, DexEncodedField> supportedFields;
    private final Map<DexMethod, MethodAnnotation> methodAnnotations;
    private final Map<DexField, FieldAnnotation> fieldAnnotations;

    private SupportedClass(
        DexClass clazz,
        ClassAnnotation classAnnotation,
        SortedMap<DexMethod, DexEncodedMethod> supportedMethods,
        SortedMap<DexField, DexEncodedField> supportedFields,
        Map<DexMethod, MethodAnnotation> methodAnnotations,
        Map<DexField, FieldAnnotation> fieldAnnotations) {
      this.clazz = clazz;
      this.classAnnotation = classAnnotation;
      this.supportedMethods = supportedMethods;
      this.supportedFields = supportedFields;
      this.methodAnnotations = methodAnnotations;
      this.fieldAnnotations = fieldAnnotations;
    }

    public DexType getType() {
      return clazz.type;
    }

    public DexClass getClazz() {
      return clazz;
    }

    public ClassAnnotation getClassAnnotation() {
      return classAnnotation;
    }

    public Collection<DexEncodedMethod> getSupportedMethods() {
      // Since the map is sorted, the values are sorted.
      return supportedMethods.values();
    }

    public void forEachMethodAndAnnotation(
        BiConsumer<DexEncodedMethod, MethodAnnotation> biConsumer) {
      for (DexEncodedMethod supportedMethod : supportedMethods.values()) {
        biConsumer.accept(supportedMethod, getMethodAnnotation(supportedMethod.getReference()));
      }
    }

    public MethodAnnotation getMethodAnnotation(DexMethod method) {
      return methodAnnotations.get(method);
    }

    public void forEachFieldAndAnnotation(BiConsumer<DexEncodedField, FieldAnnotation> biConsumer) {
      for (DexEncodedField supportedField : supportedFields.values()) {
        biConsumer.accept(supportedField, getFieldAnnotation(supportedField.getReference()));
      }
    }

    public FieldAnnotation getFieldAnnotation(DexField field) {
      return fieldAnnotations.get(field);
    }

    static Builder builder(DexClass clazz) {
      return new Builder(clazz);
    }

    static class Builder {

      private final DexClass clazz;
      private ClassAnnotation classAnnotation;
      private final Map<DexMethod, DexEncodedMethod> supportedMethods = new IdentityHashMap<>();
      private final Map<DexField, DexEncodedField> supportedFields = new IdentityHashMap<>();
      private final Map<DexMethod, MethodAnnotation> methodAnnotations = new HashMap<>();
      private final Map<DexField, FieldAnnotation> fieldAnnotations = new HashMap<>();

      private Builder(DexClass clazz) {
        this.clazz = clazz;
      }

      public void forEachFieldsAndMethods(
          TriConsumer<DexClass, Collection<DexEncodedField>, Collection<DexEncodedMethod>>
              triConsumer) {
        triConsumer.accept(clazz, supportedFields.values(), supportedMethods.values());
      }

      void forEachMethod(BiConsumer<DexClass, DexEncodedMethod> biConsumer) {
        for (DexEncodedMethod dexEncodedMethod : supportedMethods.values()) {
          biConsumer.accept(clazz, dexEncodedMethod);
        }
      }

      void forEachField(BiConsumer<DexClass, DexEncodedField> biConsumer) {
        for (DexEncodedField dexEncodedField : supportedFields.values()) {
          biConsumer.accept(clazz, dexEncodedField);
        }
      }

      @SuppressWarnings("ReferenceEquality")
      void addSupportedMethod(DexEncodedMethod method) {
        assert method.getHolderType() == clazz.type;
        supportedMethods.put(method.getReference(), method);
      }

      @SuppressWarnings("ReferenceEquality")
      void addSupportedField(DexEncodedField field) {
        assert field.getHolderType() == clazz.type;
        supportedFields.put(field.getReference(), field);
      }

      @SuppressWarnings("ReferenceEquality")
      void annotateClass(ClassAnnotation annotation) {
        assert annotation != null;
        assert classAnnotation == null || annotation == classAnnotation;
        classAnnotation = annotation;
      }

      @SuppressWarnings("ReferenceEquality")
      void annotateMethod(DexMethod method, MethodAnnotation annotation) {
        assert method.getHolderType() == clazz.type;
        MethodAnnotation prev =
            methodAnnotations.getOrDefault(method, MethodAnnotation.getDefault());
        methodAnnotations.put(method, annotation.combine(prev));
      }

      @SuppressWarnings("ReferenceEquality")
      void annotateField(DexField field, FieldAnnotation annotation) {
        assert field.getHolderType() == clazz.type;
        FieldAnnotation prev = fieldAnnotations.getOrDefault(field, FieldAnnotation.getDefault());
        fieldAnnotations.put(field, annotation.combine(prev));
      }

      SupportedClass build() {
        return new SupportedClass(
            clazz,
            classAnnotation,
            ImmutableSortedMap.copyOf(supportedMethods),
            ImmutableSortedMap.copyOf(supportedFields),
            methodAnnotations,
            fieldAnnotations);
      }
    }
  }

  static Builder builder() {
    return new Builder();
  }

  static class Builder {

    Map<DexType, SupportedClass.Builder> supportedClassBuilders = new IdentityHashMap<>();
    private List<DexMethod> extraMethods = ImmutableList.of();
    private List<DexField> extraFields = ImmutableList.of();

    ClassAnnotation getClassAnnotation(DexType type) {
      SupportedClass.Builder builder = supportedClassBuilders.get(type);
      assert builder != null;
      return builder.classAnnotation;
    }

    void forEachClassFieldsAndMethods(
        TriConsumer<DexClass, Collection<DexEncodedField>, Collection<DexEncodedMethod>>
            triConsumer) {
      supportedClassBuilders
          .values()
          .forEach(classBuilder -> classBuilder.forEachFieldsAndMethods(triConsumer));
    }

    void forEachClassAndMethod(BiConsumer<DexClass, DexEncodedMethod> biConsumer) {
      supportedClassBuilders
          .values()
          .forEach(classBuilder -> classBuilder.forEachMethod(biConsumer));
    }

    void forEachClassAndField(BiConsumer<DexClass, DexEncodedField> biConsumer) {
      supportedClassBuilders
          .values()
          .forEach(classBuilder -> classBuilder.forEachField(biConsumer));
    }

    void addSupportedMethod(DexClass holder, DexEncodedMethod method) {
      SupportedClass.Builder classBuilder =
          supportedClassBuilders.computeIfAbsent(
              holder.type, clazz -> SupportedClass.builder(holder));
      classBuilder.addSupportedMethod(method);
    }

    void addSupportedField(DexClass holder, DexEncodedField field) {
      SupportedClass.Builder classBuilder =
          supportedClassBuilders.computeIfAbsent(
              holder.type, clazz -> SupportedClass.builder(holder));
      classBuilder.addSupportedField(field);
    }

    void annotateClass(DexType type, ClassAnnotation annotation) {
      SupportedClass.Builder classBuilder = supportedClassBuilders.get(type);
      assert classBuilder != null;
      classBuilder.annotateClass(annotation);
    }

    void annotateMethod(DexMethod method, MethodAnnotation annotation) {
      SupportedClass.Builder classBuilder = supportedClassBuilders.get(method.getHolderType());
      assert classBuilder != null;
      classBuilder.annotateMethod(method, annotation);
    }

    void annotateField(DexField field, FieldAnnotation annotation) {
      SupportedClass.Builder classBuilder = supportedClassBuilders.get(field.getHolderType());
      assert classBuilder != null;
      classBuilder.annotateField(field, annotation);
    }

    void annotateMethodIfPresent(DexMethod method, MethodAnnotation annotation) {
      SupportedClass.Builder classBuilder = supportedClassBuilders.get(method.getHolderType());
      if (classBuilder == null) {
        return;
      }
      annotateMethod(method, annotation);
    }

    public Map<DexField, FieldAnnotation> getFieldAnnotations(DexClass clazz) {
      SupportedClass.Builder classBuilder = supportedClassBuilders.get(clazz.getType());
      assert classBuilder != null;
      return classBuilder.fieldAnnotations;
    }

    Map<DexMethod, MethodAnnotation> getMethodAnnotations(DexClass clazz) {
      SupportedClass.Builder classBuilder = supportedClassBuilders.get(clazz.getType());
      assert classBuilder != null;
      return classBuilder.methodAnnotations;
    }

    public void setExtraMethods(List<DexMethod> extraMethods) {
      this.extraMethods = extraMethods;
    }

    public void setExtraFields(List<DexField> extraFields) {
      this.extraFields = extraFields;
    }

    public boolean hasOnlyExtraMethods() {
      return supportedClassBuilders.isEmpty();
    }

    SupportedClasses build() {
      Map<DexType, SupportedClass> map = new IdentityHashMap<>();
      supportedClassBuilders.forEach(
          (type, classBuilder) -> {
            map.put(type, classBuilder.build());
          });
      return new SupportedClasses(ImmutableSortedMap.copyOf(map), extraMethods, extraFields);
    }
  }

  static class ClassAnnotation {

    private final boolean additionalMembersOnClass;
    private final boolean fullySupported;
    // Members in latest android.jar but unsupported.
    private final List<DexField> unsupportedFields;
    private final List<DexMethod> unsupportedMethods;

    public ClassAnnotation(
        boolean fullySupported,
        List<DexField> unsupportedFields,
        List<DexMethod> unsupportedMethods) {
      this.additionalMembersOnClass = false;
      this.fullySupported = fullySupported;
      unsupportedFields.sort(Comparator.naturalOrder());
      this.unsupportedFields = unsupportedFields;
      unsupportedMethods.sort(Comparator.naturalOrder());
      this.unsupportedMethods = ImmutableList.copyOf(unsupportedMethods);
    }

    private ClassAnnotation() {
      this.additionalMembersOnClass = true;
      this.fullySupported = false;
      this.unsupportedFields = ImmutableList.of();
      this.unsupportedMethods = ImmutableList.of();
    }

    private static final ClassAnnotation ADDITIONNAL_MEMBERS_ON_CLASS = new ClassAnnotation();

    public static ClassAnnotation getAdditionnalMembersOnClass() {
      return ADDITIONNAL_MEMBERS_ON_CLASS;
    }

    public boolean isAdditionalMembersOnClass() {
      return additionalMembersOnClass;
    }

    public boolean isFullySupported() {
      return fullySupported;
    }

    public List<DexField> getUnsupportedFields() {
      return unsupportedFields;
    }

    public List<DexMethod> getUnsupportedMethods() {
      return unsupportedMethods;
    }
  }

  public abstract static class MemberAnnotation {
    final boolean unsupportedInMinApiRange;
    final AndroidApiLevel minRange;
    final AndroidApiLevel maxRange;

    MemberAnnotation(
        boolean unsupportedInMinApiRange, AndroidApiLevel minRange, AndroidApiLevel maxRange) {
      checkValidRange(unsupportedInMinApiRange, minRange, maxRange);
      this.unsupportedInMinApiRange = unsupportedInMinApiRange;
      this.minRange = minRange;
      this.maxRange = maxRange;
    }

    private static void checkValidRange(
        boolean unsupportedInMinApiRange, AndroidApiLevel minRange, AndroidApiLevel maxRange) {
      if (unsupportedInMinApiRange) {
        assert minRange != null;
        assert maxRange != null;
        if (minRange.isGreaterThan(maxRange)) {
          throw new IllegalArgumentException(
              "Invalid min API range [" + minRange + ", " + maxRange + "].");
        }
        if (maxRange.isGreaterThanOrEqualTo(AndroidApiLevel.EXTENSION)) {
          throw new IllegalArgumentException(
              "EXTENSION is not allowed in min API range [" + minRange + ", " + maxRange + "].");
        }
      } else {
        assert minRange == null;
        assert maxRange == null;
      }
    }

    public boolean isUnsupportedInMinApiRange() {
      return unsupportedInMinApiRange;
    }

    public AndroidApiLevel getMinRange() {
      return minRange;
    }

    public AndroidApiLevel getMaxRange() {
      return maxRange;
    }

    private static boolean isContiguous(AndroidApiLevel prev, AndroidApiLevel next) {
      assert prev != null;
      assert next != null;
      if (prev.isEqualTo(AndroidApiLevel.EXTENSION) || next.isEqualTo(AndroidApiLevel.EXTENSION)) {
        return false;
      }
      List<AndroidApiLevel> apiLevels = AndroidApiLevel.getAndroidApiLevelsSorted();
      int prevIndex = apiLevels.indexOf(prev);
      assert prevIndex >= 0;
      return prevIndex + 1 < apiLevels.size() && apiLevels.get(prevIndex + 1).isEqualTo(next);
    }

    Pair<AndroidApiLevel, AndroidApiLevel> combineRange(MemberAnnotation other) {
      if (!unsupportedInMinApiRange && !other.unsupportedInMinApiRange) {
        return null;
      }
      if (!unsupportedInMinApiRange || !other.unsupportedInMinApiRange) {
        return unsupportedInMinApiRange
            ? Pair.create(minRange, maxRange)
            : Pair.create(other.minRange, other.maxRange);
      }
      // Merge ranges if contiguous or throw.
      if (isContiguous(maxRange, other.minRange)) {
        return Pair.create(minRange, other.maxRange);
      }
      if (isContiguous(other.maxRange, minRange)) {
        return Pair.create(other.minRange, maxRange);
      }
      throw new RuntimeException(
          "Cannot merge ranges ["
              + minRange
              + ", "
              + maxRange
              + "] and ["
              + other.minRange
              + ", "
              + other.maxRange
              + "].");
    }
  }

  public static class FieldAnnotation extends MemberAnnotation {

    private static final FieldAnnotation DEFAULT = new FieldAnnotation(false, null, null);

    FieldAnnotation(
        boolean unsupportedInMinApiRange, AndroidApiLevel minRange, AndroidApiLevel maxRange) {
      super(unsupportedInMinApiRange, minRange, maxRange);
    }

    public static FieldAnnotation getDefault() {
      return DEFAULT;
    }

    public static FieldAnnotation createMissingInMinApi(AndroidApiLevel api) {
      return new FieldAnnotation(true, api, api);
    }

    @SuppressWarnings("ReferenceEquality")
    public FieldAnnotation combine(FieldAnnotation other) {
      if (this == getDefault()) {
        return other;
      }
      if (other == getDefault()) {
        return this;
      }
      Pair<AndroidApiLevel, AndroidApiLevel> newRange = combineRange(other);
      return new FieldAnnotation(
          unsupportedInMinApiRange || other.unsupportedInMinApiRange,
          newRange == null ? null : newRange.getFirst(),
          newRange == null ? null : newRange.getSecond());
    }
  }

  public static class MethodAnnotation extends MemberAnnotation {

    private static final MethodAnnotation COVARIANT_RETURN_SUPPORTED =
        new MethodAnnotation(false, false, true, false, null, null);
    private static final MethodAnnotation DEFAULT =
        new MethodAnnotation(false, false, false, false, null, null);
    private static final MethodAnnotation PARALLEL_STREAM_METHOD =
        new MethodAnnotation(true, false, false, false, null, null);
    private static final MethodAnnotation MISSING_FROM_LATEST_ANDROID_JAR =
        new MethodAnnotation(false, true, false, false, null, null);

    // ParallelStream methods are not supported when the runtime api level is strictly below 21.
    final boolean parallelStreamMethod;
    // Methods not in the latest android jar but still fully supported.
    final boolean missingFromLatestAndroidJar;
    // Methods not supported in a given min api range.
    final boolean covariantReturnSupported;

    MethodAnnotation(
        boolean parallelStreamMethod,
        boolean missingFromLatestAndroidJar,
        boolean covariantReturnSupported,
        boolean unsupportedInMinApiRange,
        AndroidApiLevel minRange,
        AndroidApiLevel maxRange) {
      super(unsupportedInMinApiRange, minRange, maxRange);
      this.parallelStreamMethod = parallelStreamMethod;
      this.missingFromLatestAndroidJar = missingFromLatestAndroidJar;
      this.covariantReturnSupported = covariantReturnSupported;
    }

    public static MethodAnnotation getCovariantReturnSupported() {
      return COVARIANT_RETURN_SUPPORTED;
    }

    public static MethodAnnotation getDefault() {
      return DEFAULT;
    }

    public static MethodAnnotation getParallelStreamMethod() {
      return PARALLEL_STREAM_METHOD;
    }

    public static MethodAnnotation getMissingFromLatestAndroidJar() {
      return MISSING_FROM_LATEST_ANDROID_JAR;
    }

    public static MethodAnnotation createMissingInMinApi(AndroidApiLevel api) {
      return new MethodAnnotation(false, false, false, true, api, api);
    }

    public boolean isCovariantReturnSupported() {
      return covariantReturnSupported;
    }

    @SuppressWarnings("ReferenceEquality")
    public MethodAnnotation combine(MethodAnnotation other) {
      if (this == getDefault()) {
        return other;
      }
      if (other == getDefault()) {
        return this;
      }
      Pair<AndroidApiLevel, AndroidApiLevel> newRange = combineRange(other);
      return new MethodAnnotation(
          parallelStreamMethod || other.parallelStreamMethod,
          missingFromLatestAndroidJar || other.missingFromLatestAndroidJar,
          covariantReturnSupported || other.covariantReturnSupported,
          unsupportedInMinApiRange || other.unsupportedInMinApiRange,
          newRange == null ? null : newRange.getFirst(),
          newRange == null ? null : newRange.getSecond());
    }
  }
}
