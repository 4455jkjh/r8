// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.androidx;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import androidx.annotation.keep.Unspecified;
import androidx.annotation.keep.UsesReflectionToAccessAnnotatedField;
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
public class KeepUsesReflectionToAccessAnnotatedFieldTest extends KeepAnnoTestExtractedRulesBase {

  private static final String KEEP_VARIANT = "-keepclasseswithmembers";
  private static final String CONDITION_METHOD_FOO = "{ void foo(java.lang.Class); }";
  private static final String CONDITION_NO_ARGS_INIT = "{ void <init>(); }";
  private static final String CONDITION_INT_INIT = "{ void <init>(int); }";
  private static final String CONDITION_FIELD_BAR = "{ int bar; }";

  @Parameterized.Parameters(name = "{0}, {1}")
  public static Collection<Object[]> data() {
    return buildParameters(
        createParametersR8RulesOnly(getTestParameters().withNoneRuntime().build()),
        getKotlinTestParameters().withLatestCompiler().build());
  }

  private static final class ExpectedAccessAnnotatedFieldSpec {
    final String fieldAnnotatedBy;
    final String classAnnotatedBy;
    final String targetClass;
    final boolean includeSubclasses;

    ExpectedAccessAnnotatedFieldSpec(
        Class<?> fieldAnnotatedBy,
        Class<?> classAnnotatedBy,
        Class<?> targetClass,
        boolean includeSubclasses) {
      this.fieldAnnotatedBy = fieldAnnotatedBy.getTypeName();
      this.classAnnotatedBy = classAnnotatedBy != null ? classAnnotatedBy.getTypeName() : null;
      this.targetClass = targetClass != null ? targetClass.getTypeName() : null;
      this.includeSubclasses = includeSubclasses;
    }

    String getConsequentMember() {
      return "{ @" + fieldAnnotatedBy + " *** *; }";
    }
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass,
      String conditionMembers,
      List<ExpectedAccessAnnotatedFieldSpec> specs) {
    Consumer<ExpectedKeepRule.Builder> setCondition =
        b -> {
          b.setConditionClass(conditionClass);
          if (conditionMembers != null) {
            b.setConditionMembers(conditionMembers);
          }
        };
    ExpectedRules.Builder builder = ExpectedRules.builder();
    for (ExpectedAccessAnnotatedFieldSpec spec : specs) {
      String consequentMember = spec.getConsequentMember();
      if (spec.targetClass == null) {
        ExpectedKeepRule.Builder ruleBuilder =
            ExpectedKeepRule.builder()
                .apply(setCondition)
                .setKeepVariant(KEEP_VARIANT)
                .setConsequentClass("**")
                .setConsequentMembers(consequentMember);
        if (spec.classAnnotatedBy != null) {
          ruleBuilder.setConsequentClassAnnotation(spec.classAnnotatedBy);
        }
        builder.add(ruleBuilder.build());
      } else {
        ExpectedKeepRule.Builder exactRuleBuilder =
            ExpectedKeepRule.builder()
                .apply(setCondition)
                .setKeepVariant(KEEP_VARIANT)
                .setConsequentClass(spec.targetClass)
                .setConsequentMembers(consequentMember);
        if (spec.classAnnotatedBy != null) {
          exactRuleBuilder.setConsequentClassAnnotation(spec.classAnnotatedBy);
        }
        builder.add(exactRuleBuilder.build());
        if (spec.includeSubclasses) {
          ExpectedKeepRule.Builder subRuleBuilder =
              ExpectedKeepRule.builder()
                  .apply(setCondition)
                  .setKeepVariant(KEEP_VARIANT)
                  .setConsequentExtendsClass(spec.targetClass)
                  .setConsequentMembers(consequentMember);
          if (spec.classAnnotatedBy != null) {
            subRuleBuilder.setConsequentClassAnnotation(spec.classAnnotatedBy);
          }
          builder.add(subRuleBuilder.build());
        }
      }
    }
    return builder.build();
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass,
      String conditionMembers,
      Class<?> fieldAnnotatedBy,
      Class<?> classAnnotatedBy,
      Class<?> targetClass,
      boolean includeSubclasses) {
    return getExpectedRulesJava(
        conditionClass,
        conditionMembers,
        ImmutableList.of(
            new ExpectedAccessAnnotatedFieldSpec(
                fieldAnnotatedBy, classAnnotatedBy, targetClass, includeSubclasses)));
  }

  private static void buildUsesReflectionToAccessAnnotatedField(
      AnnotationBuilder builder,
      Object fieldAnnotatedBy,
      Object classAnnotatedBy,
      Object targetClass) {
    AnnotationContentBuilder ab =
        builder.setAnnotationClass(
            Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class));
    if (fieldAnnotatedBy instanceof String) {
      ab.setField("fieldAnnotatedByName", fieldAnnotatedBy);
    } else if (fieldAnnotatedBy != null) {
      assertTrue(fieldAnnotatedBy instanceof Class<?> || fieldAnnotatedBy instanceof Type);
      ab.setField("fieldAnnotatedBy", fieldAnnotatedBy);
    }
    if (classAnnotatedBy instanceof String) {
      ab.setField("classAnnotatedByName", classAnnotatedBy);
    } else if (classAnnotatedBy != null) {
      assertTrue(classAnnotatedBy instanceof Class<?> || classAnnotatedBy instanceof Type);
      ab.setField("classAnnotatedBy", classAnnotatedBy);
    }
    if (targetClass instanceof String) {
      ab.setField("className", targetClass);
    } else if (targetClass != null) {
      assertTrue(targetClass instanceof Class<?> || targetClass instanceof Type);
      ab.setField("classConstant", targetClass);
    }
  }

  private static void buildUsesReflectionToAccessAnnotatedFieldMultiple(
      AnnotationBuilder builder, List<Consumer<AnnotationBuilder>> entries) {
    builder
        .setAnnotationClass(
            Reference.classFromBinaryName(
                Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class).getBinaryName()
                    + "$Container"))
        .buildArray(
            "value",
            arrayBuilder -> {
              for (Consumer<AnnotationBuilder> entry : entries) {
                arrayBuilder.setAnnotationField(null, entry);
              }
            });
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
  public void testFieldAnnotatedByOnlyOnAllTargets() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, FieldAnno1.class, null, null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, FieldAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, FieldAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, FieldAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, FieldAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, FieldAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                intConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, FieldAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_INT_INIT, FieldAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, FieldAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_FIELD_BAR, FieldAnno1.class, null, null, true));
  }

  @Test
  public void testFieldAnnotatedByNameOnly() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, FieldAnno1.class.getTypeName(), null, null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, FieldAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, FieldAnno1.class.getTypeName(), null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, FieldAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, FieldAnno1.class.getTypeName(), null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_FIELD_BAR, FieldAnno1.class, null, null, true));
  }

  @Test
  public void testFieldAnnotatedByWithClassAnnotatedByCombinations() throws Exception {
    List<Object> fieldAnnos = ImmutableList.of(FieldAnno1.class, FieldAnno1.class.getTypeName());
    List<Object> classAnnos = ImmutableList.of(ClassAnno1.class, ClassAnno1.class.getTypeName());
    for (Object fieldAnno : fieldAnnos) {
      for (Object classAnno : classAnnos) {
        testExtractedRules(
            ImmutableList.of(
                setAnnotationOnMethod(
                    ClassWithAnnotation.class,
                    MethodPredicate.onName("foo"),
                    builder ->
                        buildUsesReflectionToAccessAnnotatedField(
                            builder, fieldAnno, classAnno, null))),
            getExpectedRulesJava(
                ClassWithAnnotation.class,
                CONDITION_METHOD_FOO,
                FieldAnno1.class,
                ClassAnno1.class,
                null,
                true));
      }
    }
  }

  @Test
  public void testWithTargetClassFilter() throws Exception {
    for (Object targetClass : ImmutableList.of(KeptClass.class, KeptClass.class.getTypeName())) {
      testExtractedRules(
          ImmutableList.of(
              setAnnotationOnMethod(
                  ClassWithAnnotation.class,
                  MethodPredicate.onName("foo"),
                  builder ->
                      buildUsesReflectionToAccessAnnotatedField(
                          builder, FieldAnno1.class, null, targetClass))),
          getExpectedRulesJava(
              ClassWithAnnotation.class,
              CONDITION_METHOD_FOO,
              FieldAnno1.class,
              null,
              KeptClass.class,
              true));
      testExtractedRules(
          ImmutableList.of(
              setAnnotationOnMethod(
                  ClassWithAnnotation.class,
                  MethodPredicate.onName("foo"),
                  builder ->
                      buildUsesReflectionToAccessAnnotatedField(
                          builder, FieldAnno1.class, ClassAnno1.class, targetClass))),
          getExpectedRulesJava(
              ClassWithAnnotation.class,
              CONDITION_METHOD_FOO,
              FieldAnno1.class,
              ClassAnno1.class,
              KeptClass.class,
              true));
    }
  }

  @Test
  public void testIncludeSubclassesFalse() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class))
                        .setField("fieldAnnotatedBy", FieldAnno1.class)
                        .setField("classAnnotatedBy", ClassAnno1.class)
                        .setField("classConstant", KeptClass.class)
                        .setField("includeSubclasses", false))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            FieldAnno1.class,
            ClassAnno1.class,
            KeptClass.class,
            false));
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
                            Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class))
                        .setField("fieldAnnotatedBy", FieldAnno1.class)
                        .setField("fieldAnnotatedByName", "")
                        .setField("classAnnotatedBy", Unspecified.class)
                        .setField("classAnnotatedByName", "")
                        .setField("classConstant", Unspecified.class)
                        .setField("className", ""))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, FieldAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class))
                        .setField("fieldAnnotatedBy", Unspecified.class)
                        .setField("fieldAnnotatedByName", FieldAnno1.class.getTypeName())
                        .setField("classAnnotatedBy", ClassAnno1.class)
                        .setField("classAnnotatedByName", "")
                        .setField("classConstant", KeptClass.class)
                        .setField("className", ""))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            FieldAnno1.class,
            ClassAnno1.class,
            KeptClass.class,
            true));
  }

  @Test
  public void testMultipleAnnotationsOnClassMethodConstructorAndField() throws Exception {
    List<Consumer<AnnotationBuilder>> entries =
        ImmutableList.of(
            b -> buildUsesReflectionToAccessAnnotatedField(b, FieldAnno1.class, null, null),
            b ->
                buildUsesReflectionToAccessAnnotatedField(
                    b, FieldAnno2.class.getTypeName(), ClassAnno1.class, null),
            b ->
                buildUsesReflectionToAccessAnnotatedField(
                    b, FieldAnno1.class, ClassAnno2.class.getTypeName(), KeptClass.class));
    List<ExpectedAccessAnnotatedFieldSpec> expectedSpecs =
        ImmutableList.of(
            new ExpectedAccessAnnotatedFieldSpec(FieldAnno1.class, null, null, true),
            new ExpectedAccessAnnotatedFieldSpec(FieldAnno2.class, ClassAnno1.class, null, true),
            new ExpectedAccessAnnotatedFieldSpec(
                FieldAnno1.class, ClassAnno2.class, KeptClass.class, true));

    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToAccessAnnotatedFieldMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder -> buildUsesReflectionToAccessAnnotatedFieldMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_METHOD_FOO, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder -> buildUsesReflectionToAccessAnnotatedFieldMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder -> buildUsesReflectionToAccessAnnotatedFieldMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_FIELD_BAR, expectedSpecs));
  }

  @Test
  public void testInvalidMissingFieldAnnotatedBy() throws Exception {
    List<byte[]> invalidInputs =
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToAccessAnnotatedField(builder, null, null, null)),
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, null, ClassAnno1.class, null)),
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, null, ClassAnno1.class, KeptClass.class)),
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedField(
                        builder, null, null, KeptClass.class.getTypeName())));
    for (byte[] bytes : invalidInputs) {
      KeepAnnotationParserException error =
          assertThrows(
              KeepAnnotationParserException.class,
              () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
      assertThat(
          error.getMessage(),
          containsString("Expected one of 'fieldAnnotatedBy' or 'fieldAnnotatedByName'"));
    }
  }

  @Test
  public void testInvalidMutuallyExclusiveFieldAnnotatedBy() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class))
                    .setField("fieldAnnotatedBy", FieldAnno1.class)
                    .setField("fieldAnnotatedByName", FieldAnno1.class.getTypeName()));
    KeepAnnotationParserException error =
        assertThrows(
            KeepAnnotationParserException.class,
            () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    assertThat(error.getMessage(), containsString("Mutually exclusive"));
    assertThat(error.getMessage(), containsString("fieldAnnotatedBy"));
    assertThat(error.getMessage(), containsString("fieldAnnotatedByName"));
  }

  @Test
  public void testInvalidMutuallyExclusiveClassAnnotatedBy() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class))
                    .setField("fieldAnnotatedBy", FieldAnno1.class)
                    .setField("classAnnotatedBy", ClassAnno1.class)
                    .setField("classAnnotatedByName", ClassAnno1.class.getTypeName()));
    KeepAnnotationParserException error =
        assertThrows(
            KeepAnnotationParserException.class,
            () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    assertThat(error.getMessage(), containsString("Mutually exclusive"));
    assertThat(error.getMessage(), containsString("classAnnotatedBy"));
    assertThat(error.getMessage(), containsString("classAnnotatedByName"));
  }

  @Test
  public void testInvalidMutuallyExclusiveClassConstantAndClassName() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class))
                    .setField("fieldAnnotatedBy", FieldAnno1.class)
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
  public void testInvalidUnexpectedProperty() throws Exception {
    for (String badProperty : ImmutableList.of("unknownProperty", "fieldName", "fieldTypeName")) {
      byte[] bytes =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class))
                      .setField("fieldAnnotatedBy", FieldAnno1.class)
                      .setField(badProperty, "foo"));
      assertThrows(
          KeepAnnotationParserException.class,
          () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    }
    byte[] badArray =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToAccessAnnotatedField.class))
                    .setField("fieldAnnotatedBy", FieldAnno1.class)
                    .setArray("parameterTypes", int.class));
    assertThrows(
        KeepAnnotationParserException.class,
        () -> testExtractedRules(ImmutableList.of(badArray), ExpectedRules.builder().build()));
  }

  @Target(ElementType.TYPE)
  @Retention(RetentionPolicy.RUNTIME)
  @interface ClassAnno1 {}

  @Target(ElementType.TYPE)
  @Retention(RetentionPolicy.RUNTIME)
  @interface ClassAnno2 {}

  @Target(ElementType.FIELD)
  @Retention(RetentionPolicy.RUNTIME)
  @interface FieldAnno1 {}

  @Target(ElementType.FIELD)
  @Retention(RetentionPolicy.RUNTIME)
  @interface FieldAnno2 {}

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
        System.out.println(clazz.getDeclaredFields().length + bar);
      }
    }

    public static void main(String[] args) throws Exception {
      ClassWithAnnotation instance = new ClassWithAnnotation();
      instance.bar = args.length == 0 ? 0 : 1;
      instance.foo(args.length == 0 ? KeptClass.class : null);
    }
  }

  @ClassAnno1
  @ClassAnno2
  static class KeptClass {
    @FieldAnno1 @FieldAnno2 public int f1;

    @FieldAnno1 public String f2;
  }
}
