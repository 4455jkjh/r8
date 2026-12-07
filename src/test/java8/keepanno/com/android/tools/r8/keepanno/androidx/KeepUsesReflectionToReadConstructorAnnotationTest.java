// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.androidx;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import androidx.annotation.keep.Unspecified;
import androidx.annotation.keep.UsesReflectionToReadConstructorAnnotation;
import com.android.tools.r8.keepanno.ast.KeepAnnotationParserException;
import com.android.tools.r8.references.MethodReference;
import com.android.tools.r8.references.Reference;
import com.android.tools.r8.transformers.ClassFileTransformer.AnnotationBuilder;
import com.android.tools.r8.transformers.ClassFileTransformer.AnnotationContentBuilder;
import com.android.tools.r8.transformers.ClassFileTransformer.FieldPredicate;
import com.android.tools.r8.transformers.ClassFileTransformer.MethodPredicate;
import com.google.common.collect.ImmutableList;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.objectweb.asm.Type;

@RunWith(Parameterized.class)
public class KeepUsesReflectionToReadConstructorAnnotationTest
    extends KeepAnnoTestExtractedRulesBase {

  private static final String KEEP_VARIANT_RETAIN_CONSTRUCTOR_ANNOTATION =
      "-keepclassmembers,allowshrinking,allowoptimization,allowobfuscation";
  private static final String KEEP_VARIANT_ANNO_CLASS_CONSTANT =
      "-keep,allowoptimization,allowobfuscation";
  private static final String KEEP_VARIANT_ANNO_CLASS_NAME = "-keep,allowoptimization";
  private static final String FINALIZE_MEMBER = "{ void finalize(); }";

  private static final String CONDITION_METHOD_FOO = "{ void foo(java.lang.Class); }";
  private static final String CONDITION_NO_ARGS_INIT = "{ void <init>(); }";
  private static final String CONDITION_INT_INIT = "{ void <init>(int); }";

  @Parameterized.Parameters(name = "{0}, {1}")
  public static Collection<Object[]> data() {
    return buildParameters(
        createParametersR8RulesOnly(getTestParameters().withNoneRuntime().build()),
        getKotlinTestParameters().withLatestCompiler().build());
  }

  private static final class ExpectedReadAnnotationSpec {
    final String annotationClass;
    final boolean annotationByName;
    final String targetClass;
    final boolean includeSubclasses;
    final String parameters;

    ExpectedReadAnnotationSpec(
        Class<?> annotationClass,
        boolean annotationByName,
        Class<?> targetClass,
        boolean includeSubclasses) {
      this(annotationClass, annotationByName, targetClass, includeSubclasses, "...");
    }

    ExpectedReadAnnotationSpec(
        Class<?> annotationClass,
        boolean annotationByName,
        Class<?> targetClass,
        boolean includeSubclasses,
        String parameters) {
      this.annotationClass = annotationClass.getTypeName();
      this.annotationByName = annotationByName;
      this.targetClass = targetClass != null ? targetClass.getTypeName() : null;
      this.includeSubclasses = includeSubclasses;
      this.parameters = parameters;
    }

    String getConsequentMember() {
      return "{ @" + annotationClass + " void <init>(" + parameters + "); }";
    }
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass, String conditionMembers, List<ExpectedReadAnnotationSpec> specs) {
    Consumer<ExpectedKeepRule.Builder> setCondition =
        b -> {
          b.setConditionClass(conditionClass);
          if (conditionMembers != null) {
            b.setConditionMembers(conditionMembers);
          }
        };
    ExpectedRules.Builder builder =
        ExpectedRules.builder()
            .add(
                ExpectedKeepAttributesRule.buildAllRuntimeVisibleAnnotationsAndAnnotationDefault());
    for (ExpectedReadAnnotationSpec spec : specs) {
      String consequentMember = spec.getConsequentMember();
      if (spec.targetClass == null) {
        builder.add(
            ExpectedKeepRule.builder()
                .apply(setCondition)
                .setKeepVariant(KEEP_VARIANT_RETAIN_CONSTRUCTOR_ANNOTATION)
                .setConsequentClass("**")
                .setConsequentMembers(consequentMember)
                .build());
      } else {
        builder.add(
            ExpectedKeepRule.builder()
                .apply(setCondition)
                .setKeepVariant(KEEP_VARIANT_RETAIN_CONSTRUCTOR_ANNOTATION)
                .setConsequentClass(spec.targetClass)
                .setConsequentMembers(consequentMember)
                .build());
        if (spec.includeSubclasses) {
          builder.add(
              ExpectedKeepRule.builder()
                  .apply(setCondition)
                  .setKeepVariant(KEEP_VARIANT_RETAIN_CONSTRUCTOR_ANNOTATION)
                  .setConsequentExtendsClass(spec.targetClass)
                  .setConsequentMembers(consequentMember)
                  .build());
        }
      }
      builder.add(
          ExpectedKeepRule.builder()
              .apply(setCondition)
              .setKeepVariant(
                  spec.annotationByName
                      ? KEEP_VARIANT_ANNO_CLASS_NAME
                      : KEEP_VARIANT_ANNO_CLASS_CONSTANT)
              .setConsequentClass(spec.annotationClass)
              .setConsequentMembers(FINALIZE_MEMBER)
              .build());
    }
    return builder.build();
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass,
      String conditionMembers,
      Class<?> annotationClass,
      boolean annotationByName,
      Class<?> targetClass,
      boolean includeSubclasses) {
    return getExpectedRulesJava(
        conditionClass,
        conditionMembers,
        ImmutableList.of(
            new ExpectedReadAnnotationSpec(
                annotationClass, annotationByName, targetClass, includeSubclasses)));
  }

  private static void buildUsesReflectionToReadConstructorAnnotation(
      AnnotationBuilder builder, Object annotation, Object clazz) {
    buildUsesReflectionToReadConstructorAnnotation(builder, annotation, clazz, null, null);
  }

  private static void buildUsesReflectionToReadConstructorAnnotation(
      AnnotationBuilder builder,
      Object annotation,
      Object clazz,
      Object[] parameterTypes,
      String[] parameterTypeNames) {
    AnnotationContentBuilder ab =
        builder.setAnnotationClass(
            Reference.classFromClass(UsesReflectionToReadConstructorAnnotation.class));
    if (annotation instanceof String) {
      ab.setField("annotationName", annotation);
    } else if (annotation != null) {
      assertTrue(annotation instanceof Class<?> || annotation instanceof Type);
      ab.setField("annotationConstant", annotation);
    }
    if (clazz instanceof String) {
      ab.setField("className", clazz);
    } else if (clazz != null) {
      assertTrue(clazz instanceof Class<?> || clazz instanceof Type);
      ab.setField("classConstant", clazz);
    }
    if (parameterTypes != null) {
      ab.setArray("parameterTypes", parameterTypes);
    }
    if (parameterTypeNames != null) {
      ab.setArray("parameterTypeNames", (Object[]) parameterTypeNames);
    }
  }

  private static void buildUsesReflectionToReadConstructorAnnotationMultiple(
      AnnotationBuilder builder, Object anno1, Object clazz1, Object anno2, Object clazz2) {
    builder
        .setAnnotationClass(
            Reference.classFromBinaryName(
                Reference.classFromClass(UsesReflectionToReadConstructorAnnotation.class)
                        .getBinaryName()
                    + "$Container"))
        .buildArray(
            "value",
            builder1 ->
                builder1
                    .setAnnotationField(
                        null,
                        builder2 ->
                            buildUsesReflectionToReadConstructorAnnotation(builder2, anno1, clazz1))
                    .setAnnotationField(
                        null,
                        builder3 ->
                            buildUsesReflectionToReadConstructorAnnotation(
                                builder3, anno2, clazz2)));
  }

  private static MethodPredicate noArgsConstructorPredicate(Class<?> clazz) {
    MethodReference ctor =
        Reference.method(Reference.classFromClass(clazz), "<init>", ImmutableList.of(), null);
    return MethodPredicate.onReference(ctor);
  }

  private static MethodPredicate intConstructorPredicate(Class<?> clazz) {
    MethodReference ctor =
        Reference.method(
            Reference.classFromClass(clazz),
            "<init>",
            ImmutableList.of(Reference.primitiveFromDescriptor("I")),
            null);
    return MethodPredicate.onReference(ctor);
  }

  @Test
  public void testAnnotationConstantAndClassConstantAnnotatedOnClass() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, null, Anno1.class, false, KeptClass.class, true));
  }

  @Test
  public void testAnnotationConstantAndClassConstantAnnotatedOnMethod() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            Anno1.class,
            false,
            KeptClass.class,
            true));
  }

  @Test
  public void testAnnotationConstantAndClassConstantAnnotatedOnConstructor() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_NO_ARGS_INIT,
            Anno1.class,
            false,
            KeptClass.class,
            true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                intConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_INT_INIT,
            Anno1.class,
            false,
            KeptClass.class,
            true));
  }

  @Test
  public void testAnnotationConstantAndClassNameAnnotatedOnClass() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class, KeptClass.class.getTypeName()))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, null, Anno1.class, false, KeptClass.class, true));
  }

  @Test
  public void testAnnotationConstantAndClassNameAnnotatedOnMethod() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class, KeptClass.class.getTypeName()))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            Anno1.class,
            false,
            KeptClass.class,
            true));
  }

  @Test
  public void testAnnotationConstantAndClassNameAnnotatedOnConstructor() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class, KeptClass.class.getTypeName()))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_NO_ARGS_INIT,
            Anno1.class,
            false,
            KeptClass.class,
            true));
  }

  @Test
  public void testAnnotationConstantAndOmittedClassAnnotatedOnClass() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(builder, Anno1.class, null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, Anno1.class, false, null, true));
  }

  @Test
  public void testAnnotationConstantAndOmittedClassAnnotatedOnMethod() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(builder, Anno1.class, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, Anno1.class, false, null, true));
  }

  @Test
  public void testAnnotationConstantAndOmittedClassAnnotatedOnConstructor() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(builder, Anno1.class, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, Anno1.class, false, null, true));
  }

  @Test
  public void testAnnotationNameAndClassConstantAnnotatedOnClass() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class.getTypeName(), KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, null, Anno1.class, true, KeptClass.class, true));
  }

  @Test
  public void testAnnotationNameAndClassConstantAnnotatedOnMethod() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class.getTypeName(), KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            Anno1.class,
            true,
            KeptClass.class,
            true));
  }

  @Test
  public void testAnnotationNameAndClassConstantAnnotatedOnConstructor() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class.getTypeName(), KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_NO_ARGS_INIT,
            Anno1.class,
            true,
            KeptClass.class,
            true));
  }

  @Test
  public void testAnnotationNameAndClassNameAnnotatedOnClass() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class.getTypeName(), KeptClass.class.getTypeName()))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, null, Anno1.class, true, KeptClass.class, true));
  }

  @Test
  public void testAnnotationNameAndClassNameAnnotatedOnMethod() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class.getTypeName(), KeptClass.class.getTypeName()))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            Anno1.class,
            true,
            KeptClass.class,
            true));
  }

  @Test
  public void testAnnotationNameAndClassNameAnnotatedOnConstructor() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class.getTypeName(), KeptClass.class.getTypeName()))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_NO_ARGS_INIT,
            Anno1.class,
            true,
            KeptClass.class,
            true));
  }

  @Test
  public void testAnnotationNameAndOmittedClassAnnotatedOnClass() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class.getTypeName(), null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, Anno1.class, true, null, true));
  }

  @Test
  public void testAnnotationNameAndOmittedClassAnnotatedOnMethod() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class.getTypeName(), null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, Anno1.class, true, null, true));
  }

  @Test
  public void testAnnotationNameAndOmittedClassAnnotatedOnConstructor() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class.getTypeName(), null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, Anno1.class, true, null, true));
  }

  @Test
  public void testEmptyParameters() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class, KeptClass.class, new Object[0], null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(Anno1.class, false, KeptClass.class, true, ""))));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder, Anno1.class, KeptClass.class, null, new String[0]))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(Anno1.class, false, KeptClass.class, true, ""))));
  }

  @Test
  public void testParameterTypesConstants() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder,
                        Anno1.class,
                        KeptClass.class,
                        new Object[] {int.class, String.class},
                        null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class, false, KeptClass.class, true, "int, java.lang.String"))));
  }

  @Test
  public void testParameterTypeNames() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder,
                        Anno1.class.getTypeName(),
                        KeptClass.class.getTypeName(),
                        null,
                        new String[] {"int", "java.lang.String"}))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class, true, KeptClass.class, true, "int, java.lang.String"))));
  }

  @Test
  public void testPrimitiveParameterTypeNames() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotation(
                        builder,
                        Anno1.class,
                        KeptClass.class,
                        null,
                        new String[] {
                          "boolean", "byte", "short", "int", "long", "float", "double", "char",
                          "Boolean", "Byte", "Short", "Int", "Long", "Float", "Double", "Char"
                        }))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class,
                    false,
                    KeptClass.class,
                    true,
                    "boolean, byte, short, int, long, float, double, char, boolean, byte,"
                        + " short, int, long, float, double, char"))));
  }

  @Test
  public void testExplicitDefaultSentinelsTreatedAsUnset() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(
                                UsesReflectionToReadConstructorAnnotation.class))
                        .setField("annotationConstant", Anno1.class)
                        .setField("annotationName", "")
                        .setField("classConstant", Unspecified.class)
                        .setField("className", "")
                        .setArray("parameterTypes", Unspecified.class)
                        .setArray("parameterTypeNames", ""))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, Anno1.class, false, null, true));
  }

  @Test
  public void testNoIncludeSubclasses() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(
                                UsesReflectionToReadConstructorAnnotation.class))
                        .setField("annotationConstant", Anno1.class)
                        .setField("classConstant", KeptClass.class)
                        .setField("includeSubclasses", false))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            Anno1.class,
            false,
            KeptClass.class,
            false));
  }

  @Test
  public void testMultipleAnnotationsAnnotatedOnClass() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToReadConstructorAnnotationMultiple(
                        builder, Anno1.class, KeptClass.class, Anno2.class, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            null,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(Anno1.class, false, KeptClass.class, true),
                new ExpectedReadAnnotationSpec(Anno2.class, false, KeptClass.class, true))));
  }

  @Test
  public void testMultipleAnnotationsAnnotatedOnMethod() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotationMultiple(
                        builder, Anno1.class, KeptClass.class, Anno2.class, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(Anno1.class, false, KeptClass.class, true),
                new ExpectedReadAnnotationSpec(Anno2.class, false, KeptClass.class, true))));
  }

  @Test
  public void testMultipleAnnotationsAnnotatedOnConstructor() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotationMultiple(
                        builder, Anno1.class, KeptClass.class, Anno2.class, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_NO_ARGS_INIT,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(Anno1.class, false, KeptClass.class, true),
                new ExpectedReadAnnotationSpec(Anno2.class, false, KeptClass.class, true))));
  }

  @Test
  public void testMultipleAnnotationsMixedConstantNameAndOmittedClass() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadConstructorAnnotationMultiple(
                        builder, Anno1.class, KeptClass.class, Anno2.class.getTypeName(), null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(Anno1.class, false, KeptClass.class, true),
                new ExpectedReadAnnotationSpec(Anno2.class, true, null, true))));
  }

  @Test
  public void testInvalidMissingAnnotationConstantAndAnnotationName() throws Exception {
    byte[] onClass =
        setAnnotationOnClass(
            ClassWithAnnotation.class,
            builder ->
                buildUsesReflectionToReadConstructorAnnotation(builder, null, KeptClass.class));
    byte[] onMethod =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                buildUsesReflectionToReadConstructorAnnotation(builder, null, KeptClass.class));
    byte[] onConstructor =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            noArgsConstructorPredicate(ClassWithAnnotation.class),
            builder ->
                buildUsesReflectionToReadConstructorAnnotation(builder, null, KeptClass.class));
    for (byte[] bytes : ImmutableList.of(onClass, onMethod, onConstructor)) {
      KeepAnnotationParserException error =
          assertThrows(
              KeepAnnotationParserException.class,
              () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
      assertThat(
          error.getMessage(),
          containsString("Expected one of 'annotationConstant' or 'annotationName'"));
    }
  }

  @Test
  public void testInvalidBothAnnotationConstantAndAnnotationName() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToReadConstructorAnnotation.class))
                    .setField("annotationConstant", Anno1.class)
                    .setField("annotationName", Anno1.class.getTypeName()));
    KeepAnnotationParserException error =
        assertThrows(
            KeepAnnotationParserException.class,
            () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    assertThat(error.getMessage(), containsString("Mutually exclusive"));
    assertThat(error.getMessage(), containsString("annotationConstant"));
    assertThat(error.getMessage(), containsString("annotationName"));
  }

  @Test
  public void testInvalidBothClassConstantAndClassName() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToReadConstructorAnnotation.class))
                    .setField("annotationConstant", Anno1.class)
                    .setField("classConstant", KeptClass.class)
                    .setField("className", KeptClass.class.getTypeName()));
    KeepAnnotationParserException error =
        assertThrows(
            KeepAnnotationParserException.class,
            () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    assertThat(error.getMessage(), containsString("Mutually exclusive"));
    assertThat(error.getMessage(), containsString("classConstant"));
    assertThat(error.getMessage(), containsString("className"));
  }

  @Test
  public void testInvalidBothParameterTypesAndParameterTypeNames() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToReadConstructorAnnotation.class))
                    .setField("annotationConstant", Anno1.class)
                    .setArray("parameterTypes", int.class)
                    .setArray("parameterTypeNames", "int"));
    KeepAnnotationParserException error =
        assertThrows(
            KeepAnnotationParserException.class,
            () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    assertThat(error.getMessage(), containsString("Mutually exclusive"));
    assertThat(error.getMessage(), containsString("parameterTypes"));
    assertThat(error.getMessage(), containsString("parameterTypeNames"));
  }

  @Test
  public void testInvalidUnexpectedProperty() throws Exception {
    for (String badProperty : ImmutableList.of("unknownProperty", "methodName", "returnTypeName")) {
      byte[] bytes =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToReadConstructorAnnotation.class))
                      .setField("annotationConstant", Anno1.class)
                      .setField(badProperty, "foo"));
      assertThrows(
          KeepAnnotationParserException.class,
          () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    }
  }

  @Test
  public void testInvalidAnnotatedOnField() throws Exception {
    byte[] singleOnField =
        setAnnotationOnField(
            ClassWithAnnotation.class,
            FieldPredicate.onName("bar"),
            builder ->
                buildUsesReflectionToReadConstructorAnnotation(
                    builder, Anno1.class, KeptClass.class));
    byte[] multipleOnField =
        setAnnotationOnField(
            ClassWithAnnotation.class,
            FieldPredicate.onName("bar"),
            builder ->
                buildUsesReflectionToReadConstructorAnnotationMultiple(
                    builder, Anno1.class, KeptClass.class, Anno2.class, KeptClass.class));
    for (byte[] bytes : ImmutableList.of(singleOnField, multipleOnField)) {
      KeepAnnotationParserException error =
          assertThrows(
              KeepAnnotationParserException.class,
              () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
      assertThat(
          error.getMessage(),
          containsString(
              "Annotation @UsesReflectionToReadConstructorAnnotation cannot be used on fields"));
      assertThat(error.getMessage(), containsString("at field: int bar"));
    }
  }

  @Target(ElementType.CONSTRUCTOR)
  @Retention(RetentionPolicy.RUNTIME)
  @interface Anno1 {}

  @Target(ElementType.CONSTRUCTOR)
  @Retention(RetentionPolicy.RUNTIME)
  @interface Anno2 {}

  // Test class without annotation to be used by multiple tests inserting annotations using a
  // transformer.
  static class ClassWithAnnotation {

    public int bar;

    public ClassWithAnnotation() {}

    public ClassWithAnnotation(int x) {
      this.bar = x;
    }

    public void foo(Class<KeptClass> clazz) throws Exception {
      if (clazz != null) {
        System.out.println(clazz.getDeclaredConstructors().length + bar);
      }
    }

    public static void main(String[] args) throws Exception {
      ClassWithAnnotation instance = new ClassWithAnnotation();
      instance.bar = args.length == 0 ? 0 : 1;
      instance.foo(args.length == 0 ? KeptClass.class : null);
    }
  }

  static class KeptClass {
    @Anno1
    @Anno2
    public KeptClass() {}

    @Anno1
    public KeptClass(int i, String s) {}
  }
}
