// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.androidx;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import androidx.annotation.keep.Unspecified;
import androidx.annotation.keep.UsesReflectionToReadMethodAnnotation;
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
import kotlin.Unit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.objectweb.asm.Type;

@RunWith(Parameterized.class)
public class KeepUsesReflectionToReadMethodAnnotationTest extends KeepAnnoTestExtractedRulesBase {

  private static final String KEEP_VARIANT_RETAIN_METHOD_ANNOTATION =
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
    final String returnType;
    final String methodName;
    final String parameters;

    ExpectedReadAnnotationSpec(
        Class<?> annotationClass,
        boolean annotationByName,
        Class<?> targetClass,
        boolean includeSubclasses) {
      this(annotationClass, annotationByName, targetClass, includeSubclasses, "***", null, "...");
    }

    ExpectedReadAnnotationSpec(
        Class<?> annotationClass,
        boolean annotationByName,
        Class<?> targetClass,
        boolean includeSubclasses,
        String returnType,
        String methodName,
        String parameters) {
      this.annotationClass = annotationClass.getTypeName();
      this.annotationByName = annotationByName;
      this.targetClass = targetClass != null ? targetClass.getTypeName() : null;
      this.includeSubclasses = includeSubclasses;
      this.returnType = returnType;
      this.methodName = methodName;
      this.parameters = parameters;
    }

    String getConsequentMember(boolean r8) {
      String constructorPrefix = (methodName == null && r8) ? "!constructor " : "";
      String name = methodName != null ? methodName : "*";
      return "{ @"
          + annotationClass
          + " "
          + constructorPrefix
          + returnType
          + " "
          + name
          + "("
          + parameters
          + "); }";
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
      String consequentMember = spec.getConsequentMember(true);
      if (spec.targetClass == null) {
        builder.add(
            ExpectedKeepRule.builder()
                .apply(setCondition)
                .setKeepVariant(KEEP_VARIANT_RETAIN_METHOD_ANNOTATION)
                .setConsequentClass("**")
                .setConsequentMembers(consequentMember)
                .build());
      } else {
        builder.add(
            ExpectedKeepRule.builder()
                .apply(setCondition)
                .setKeepVariant(KEEP_VARIANT_RETAIN_METHOD_ANNOTATION)
                .setConsequentClass(spec.targetClass)
                .setConsequentMembers(consequentMember)
                .build());
        if (spec.includeSubclasses) {
          builder.add(
              ExpectedKeepRule.builder()
                  .apply(setCondition)
                  .setKeepVariant(KEEP_VARIANT_RETAIN_METHOD_ANNOTATION)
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

  private static void buildUsesReflectionToReadMethodAnnotation(
      AnnotationBuilder builder, Object annotation, Object clazz) {
    buildUsesReflectionToReadMethodAnnotation(builder, annotation, clazz, null, null, null, null);
  }

  private static void buildUsesReflectionToReadMethodAnnotation(
      AnnotationBuilder builder,
      Object annotation,
      Object clazz,
      String methodName,
      Object[] parameterTypes,
      String[] parameterTypeNames,
      Object returnType) {
    AnnotationContentBuilder ab =
        builder.setAnnotationClass(
            Reference.classFromClass(UsesReflectionToReadMethodAnnotation.class));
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
    if (methodName != null) {
      ab.setField("methodName", methodName);
    }
    if (parameterTypes != null) {
      ab.setArray("parameterTypes", parameterTypes);
    }
    if (parameterTypeNames != null) {
      ab.setArray("parameterTypeNames", (Object[]) parameterTypeNames);
    }
    if (returnType instanceof String) {
      ab.setField("returnTypeName", returnType);
    } else if (returnType != null) {
      assertTrue(returnType instanceof Class<?> || returnType instanceof Type);
      ab.setField("returnType", returnType);
    }
  }

  private static void buildUsesReflectionToReadMethodAnnotationMultiple(
      AnnotationBuilder builder, Object anno1, Object clazz1, Object anno2, Object clazz2) {
    builder
        .setAnnotationClass(
            Reference.classFromBinaryName(
                Reference.classFromClass(UsesReflectionToReadMethodAnnotation.class).getBinaryName()
                    + "$Container"))
        .buildArray(
            "value",
            builder1 ->
                builder1
                    .setAnnotationField(
                        null,
                        builder2 ->
                            buildUsesReflectionToReadMethodAnnotation(builder2, anno1, clazz1))
                    .setAnnotationField(
                        null,
                        builder3 ->
                            buildUsesReflectionToReadMethodAnnotation(builder3, anno2, clazz2)));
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                builder -> buildUsesReflectionToReadMethodAnnotation(builder, Anno1.class, null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, Anno1.class, false, null, true));
  }

  @Test
  public void testAnnotationConstantAndOmittedClassAnnotatedOnMethod() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder -> buildUsesReflectionToReadMethodAnnotation(builder, Anno1.class, null))),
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
                builder -> buildUsesReflectionToReadMethodAnnotation(builder, Anno1.class, null))),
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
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
                    buildUsesReflectionToReadMethodAnnotation(
                        builder, Anno1.class.getTypeName(), null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, Anno1.class, true, null, true));
  }

  @Test
  public void testExplicitMethodName() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadMethodAnnotation(
                        builder, Anno1.class, KeptClass.class, "m", null, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class, false, KeptClass.class, true, "***", "m", "..."))));
  }

  @Test
  public void testEmptyParametersAndVoidReturnType() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadMethodAnnotation(
                        builder,
                        Anno1.class,
                        KeptClass.class,
                        null,
                        new Object[0],
                        null,
                        void.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class, false, KeptClass.class, true, "void", null, ""))));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadMethodAnnotation(
                        builder, Anno1.class, KeptClass.class, "m", null, new String[0], "void"))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class, false, KeptClass.class, true, "void", "m", ""))));
  }

  @Test
  public void testParameterTypesAndReturnTypeConstants() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadMethodAnnotation(
                        builder,
                        Anno1.class,
                        KeptClass.class,
                        "m",
                        new Object[] {int.class, String.class},
                        null,
                        long.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class,
                    false,
                    KeptClass.class,
                    true,
                    "long",
                    "m",
                    "int, java.lang.String"))));
  }

  @Test
  public void testParameterTypeNamesAndReturnTypeName() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadMethodAnnotation(
                        builder,
                        Anno1.class.getTypeName(),
                        KeptClass.class.getTypeName(),
                        "m",
                        null,
                        new String[] {"int", "java.lang.String"},
                        "java.lang.Object"))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class,
                    true,
                    KeptClass.class,
                    true,
                    "java.lang.Object",
                    "m",
                    "int, java.lang.String"))));
  }

  @Test
  public void testPrimitiveAndUnitTypesAsTypeNames() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadMethodAnnotation(
                        builder,
                        Anno1.class,
                        KeptClass.class,
                        "m",
                        null,
                        new String[] {
                          "boolean", "byte", "short", "int", "long", "float", "double", "char",
                          "Boolean", "Byte", "Short", "Int", "Long", "Float", "Double", "Char"
                        },
                        "kotlin.Unit"))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class,
                    false,
                    KeptClass.class,
                    true,
                    "void",
                    "m",
                    "boolean, byte, short, int, long, float, double, char, boolean, byte,"
                        + " short, int, long, float, double, char"))));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToReadMethodAnnotation(
                        builder, Anno1.class, KeptClass.class, "m", null, null, Unit.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ImmutableList.of(
                new ExpectedReadAnnotationSpec(
                    Anno1.class, false, KeptClass.class, true, "void", "m", "..."))));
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
                            Reference.classFromClass(UsesReflectionToReadMethodAnnotation.class))
                        .setField("annotationConstant", Anno1.class)
                        .setField("annotationName", "")
                        .setField("classConstant", Unspecified.class)
                        .setField("className", "")
                        .setField("methodName", "")
                        .setArray("parameterTypes", Unspecified.class)
                        .setArray("parameterTypeNames", "")
                        .setField("returnType", Unspecified.class)
                        .setField("returnTypeName", ""))),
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
                            Reference.classFromClass(UsesReflectionToReadMethodAnnotation.class))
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
                    buildUsesReflectionToReadMethodAnnotationMultiple(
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
                    buildUsesReflectionToReadMethodAnnotationMultiple(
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
                    buildUsesReflectionToReadMethodAnnotationMultiple(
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
                    buildUsesReflectionToReadMethodAnnotationMultiple(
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
            builder -> buildUsesReflectionToReadMethodAnnotation(builder, null, KeptClass.class));
    byte[] onMethod =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder -> buildUsesReflectionToReadMethodAnnotation(builder, null, KeptClass.class));
    byte[] onConstructor =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            noArgsConstructorPredicate(ClassWithAnnotation.class),
            builder -> buildUsesReflectionToReadMethodAnnotation(builder, null, KeptClass.class));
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
                        Reference.classFromClass(UsesReflectionToReadMethodAnnotation.class))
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
                        Reference.classFromClass(UsesReflectionToReadMethodAnnotation.class))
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
                        Reference.classFromClass(UsesReflectionToReadMethodAnnotation.class))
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
  public void testInvalidBothReturnTypeAndReturnTypeName() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToReadMethodAnnotation.class))
                    .setField("annotationConstant", Anno1.class)
                    .setField("returnType", int.class)
                    .setField("returnTypeName", "int"));
    KeepAnnotationParserException error =
        assertThrows(
            KeepAnnotationParserException.class,
            () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    assertThat(error.getMessage(), containsString("Mutually exclusive"));
    assertThat(error.getMessage(), containsString("returnType"));
    assertThat(error.getMessage(), containsString("returnTypeName"));
  }

  @Test
  public void testInvalidInitializerMethodNames() throws Exception {
    for (String badMethodName : ImmutableList.of("<init>", "<clinit>")) {
      byte[] bytes =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  buildUsesReflectionToReadMethodAnnotation(
                      builder, Anno1.class, KeptClass.class, badMethodName, null, null, null));
      KeepAnnotationParserException error =
          assertThrows(
              KeepAnnotationParserException.class,
              () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
      assertThat(error.getMessage(), containsString("Method name cannot be"));
    }
  }

  @Test
  public void testInvalidUnexpectedProperty() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToReadMethodAnnotation.class))
                    .setField("annotationConstant", Anno1.class)
                    .setField("unknownProperty", "foo"));
    assertThrows(
        KeepAnnotationParserException.class,
        () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
  }

  @Test
  public void testInvalidAnnotatedOnField() throws Exception {
    byte[] singleOnField =
        setAnnotationOnField(
            ClassWithAnnotation.class,
            FieldPredicate.onName("bar"),
            builder ->
                buildUsesReflectionToReadMethodAnnotation(builder, Anno1.class, KeptClass.class));
    byte[] multipleOnField =
        setAnnotationOnField(
            ClassWithAnnotation.class,
            FieldPredicate.onName("bar"),
            builder ->
                buildUsesReflectionToReadMethodAnnotationMultiple(
                    builder, Anno1.class, KeptClass.class, Anno2.class, KeptClass.class));
    for (byte[] bytes : ImmutableList.of(singleOnField, multipleOnField)) {
      KeepAnnotationParserException error =
          assertThrows(
              KeepAnnotationParserException.class,
              () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
      assertThat(
          error.getMessage(),
          containsString(
              "Annotation @UsesReflectionToReadMethodAnnotation cannot be used on fields"));
      assertThat(error.getMessage(), containsString("at field: int bar"));
    }
  }

  @Target(ElementType.METHOD)
  @Retention(RetentionPolicy.RUNTIME)
  @interface Anno1 {}

  @Target(ElementType.METHOD)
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
        System.out.println(clazz.getDeclaredMethods().length + bar);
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
    public void m() {}

    @Anno1
    public long m(int i, String s) {
      return i;
    }
  }
}
