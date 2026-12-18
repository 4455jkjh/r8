// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.androidx;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import androidx.annotation.keep.Unspecified;
import androidx.annotation.keep.UsesReflectionToConstructAnnotated;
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
public class KeepUsesReflectionToConstructAnnotatedTest extends KeepAnnoTestExtractedRulesBase {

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

  private static final class ExpectedConstructAnnotatedSpec {
    final String classAnnotatedBy;
    final String constructorAnnotatedBy;
    final String targetClass;
    final boolean includeSubclasses;

    ExpectedConstructAnnotatedSpec(
        Class<?> classAnnotatedBy,
        Class<?> constructorAnnotatedBy,
        Class<?> targetClass,
        boolean includeSubclasses) {
      this.classAnnotatedBy = classAnnotatedBy != null ? classAnnotatedBy.getTypeName() : null;
      this.constructorAnnotatedBy =
          constructorAnnotatedBy != null ? constructorAnnotatedBy.getTypeName() : null;
      this.targetClass = targetClass != null ? targetClass.getTypeName() : null;
      this.includeSubclasses = includeSubclasses;
    }

    String getConsequentMember() {
      String annotationPrefix =
          constructorAnnotatedBy != null ? "@" + constructorAnnotatedBy + " " : "";
      return "{ " + annotationPrefix + "void <init>(...); }";
    }
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass,
      String conditionMembers,
      List<ExpectedConstructAnnotatedSpec> specs) {
    Consumer<ExpectedKeepRule.Builder> setCondition =
        b -> {
          b.setConditionClass(conditionClass);
          if (conditionMembers != null) {
            b.setConditionMembers(conditionMembers);
          }
        };
    ExpectedRules.Builder builder = ExpectedRules.builder();
    for (ExpectedConstructAnnotatedSpec spec : specs) {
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
      Class<?> classAnnotatedBy,
      Class<?> constructorAnnotatedBy,
      Class<?> targetClass,
      boolean includeSubclasses) {
    return getExpectedRulesJava(
        conditionClass,
        conditionMembers,
        ImmutableList.of(
            new ExpectedConstructAnnotatedSpec(
                classAnnotatedBy, constructorAnnotatedBy, targetClass, includeSubclasses)));
  }

  private static void buildUsesReflectionToConstructAnnotated(
      AnnotationBuilder builder,
      Object classAnnotatedBy,
      Object constructorAnnotatedBy,
      Object targetClass) {
    AnnotationContentBuilder ab =
        builder.setAnnotationClass(
            Reference.classFromClass(UsesReflectionToConstructAnnotated.class));
    if (classAnnotatedBy instanceof String) {
      ab.setField("classAnnotatedByName", classAnnotatedBy);
    } else if (classAnnotatedBy != null) {
      assertTrue(classAnnotatedBy instanceof Class<?> || classAnnotatedBy instanceof Type);
      ab.setField("classAnnotatedBy", classAnnotatedBy);
    }
    if (constructorAnnotatedBy instanceof String) {
      ab.setField("constructorAnnotatedByName", constructorAnnotatedBy);
    } else if (constructorAnnotatedBy != null) {
      assertTrue(
          constructorAnnotatedBy instanceof Class<?> || constructorAnnotatedBy instanceof Type);
      ab.setField("constructorAnnotatedBy", constructorAnnotatedBy);
    }
    if (targetClass instanceof String) {
      ab.setField("className", targetClass);
    } else if (targetClass != null) {
      assertTrue(targetClass instanceof Class<?> || targetClass instanceof Type);
      ab.setField("classConstant", targetClass);
    }
  }

  private static void buildUsesReflectionToConstructAnnotatedMultiple(
      AnnotationBuilder builder, List<Consumer<AnnotationBuilder>> entries) {
    builder
        .setAnnotationClass(
            Reference.classFromBinaryName(
                Reference.classFromClass(UsesReflectionToConstructAnnotated.class).getBinaryName()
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
  public void testClassAnnotatedByOnlyOnAllTargets() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, ClassAnno1.class, null, null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, ClassAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, ClassAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, ClassAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, ClassAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, ClassAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                intConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, ClassAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_INT_INIT, ClassAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, ClassAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_FIELD_BAR, ClassAnno1.class, null, null, true));
  }

  @Test
  public void testClassAnnotatedByNameOnly() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, ClassAnno1.class.getTypeName(), null, null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, ClassAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, ClassAnno1.class.getTypeName(), null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, ClassAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, ClassAnno1.class.getTypeName(), null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_FIELD_BAR, ClassAnno1.class, null, null, true));
  }

  @Test
  public void testConstructorAnnotatedByOnlyOnAllTargets() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToConstructAnnotated(builder, null, CtorAnno1.class, null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, null, CtorAnno1.class, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, null, CtorAnno1.class.getTypeName(), null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, null, CtorAnno1.class, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToConstructAnnotated(builder, null, CtorAnno1.class, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, null, CtorAnno1.class, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, null, CtorAnno1.class.getTypeName(), null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_FIELD_BAR, null, CtorAnno1.class, null, true));
  }

  @Test
  public void testClassAnnotatedByAndConstructorAnnotatedByCombinations() throws Exception {
    List<Object> classAnnos = ImmutableList.of(ClassAnno1.class, ClassAnno1.class.getTypeName());
    List<Object> ctorAnnos = ImmutableList.of(CtorAnno1.class, CtorAnno1.class.getTypeName());
    for (Object classAnno : classAnnos) {
      for (Object ctorAnno : ctorAnnos) {
        testExtractedRules(
            ImmutableList.of(
                setAnnotationOnMethod(
                    ClassWithAnnotation.class,
                    MethodPredicate.onName("foo"),
                    builder ->
                        buildUsesReflectionToConstructAnnotated(
                            builder, classAnno, ctorAnno, null))),
            getExpectedRulesJava(
                ClassWithAnnotation.class,
                CONDITION_METHOD_FOO,
                ClassAnno1.class,
                CtorAnno1.class,
                null,
                true));
      }
    }
  }

  @Test
  public void testWithTargetClassFilter() throws Exception {
    // classAnnotatedBy + classConstant / className.
    for (Object targetClass : ImmutableList.of(KeptClass.class, KeptClass.class.getTypeName())) {
      testExtractedRules(
          ImmutableList.of(
              setAnnotationOnMethod(
                  ClassWithAnnotation.class,
                  MethodPredicate.onName("foo"),
                  builder ->
                      buildUsesReflectionToConstructAnnotated(
                          builder, ClassAnno1.class, null, targetClass))),
          getExpectedRulesJava(
              ClassWithAnnotation.class,
              CONDITION_METHOD_FOO,
              ClassAnno1.class,
              null,
              KeptClass.class,
              true));
    }
    // constructorAnnotatedBy + classConstant / className.
    for (Object targetClass : ImmutableList.of(KeptClass.class, KeptClass.class.getTypeName())) {
      testExtractedRules(
          ImmutableList.of(
              setAnnotationOnMethod(
                  ClassWithAnnotation.class,
                  MethodPredicate.onName("foo"),
                  builder ->
                      buildUsesReflectionToConstructAnnotated(
                          builder, null, CtorAnno1.class, targetClass))),
          getExpectedRulesJava(
              ClassWithAnnotation.class,
              CONDITION_METHOD_FOO,
              null,
              CtorAnno1.class,
              KeptClass.class,
              true));
    }
    // classAnnotatedBy + constructorAnnotatedBy + classConstant.
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, ClassAnno1.class, CtorAnno1.class, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ClassAnno1.class,
            CtorAnno1.class,
            KeptClass.class,
            true));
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
                            Reference.classFromClass(UsesReflectionToConstructAnnotated.class))
                        .setField("classAnnotatedBy", ClassAnno1.class)
                        .setField("constructorAnnotatedBy", CtorAnno1.class)
                        .setField("classConstant", KeptClass.class)
                        .setField("includeSubclasses", false))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            ClassAnno1.class,
            CtorAnno1.class,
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
                            Reference.classFromClass(UsesReflectionToConstructAnnotated.class))
                        .setField("classAnnotatedBy", ClassAnno1.class)
                        .setField("classAnnotatedByName", "")
                        .setField("constructorAnnotatedBy", Unspecified.class)
                        .setField("constructorAnnotatedByName", "")
                        .setField("classConstant", Unspecified.class)
                        .setField("className", ""))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, ClassAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToConstructAnnotated.class))
                        .setField("classAnnotatedBy", Unspecified.class)
                        .setField("classAnnotatedByName", "")
                        .setField("constructorAnnotatedBy", CtorAnno1.class)
                        .setField("constructorAnnotatedByName", "")
                        .setField("classConstant", KeptClass.class)
                        .setField("className", ""))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            null,
            CtorAnno1.class,
            KeptClass.class,
            true));
  }

  @Test
  public void testMultipleAnnotationsOnClassMethodConstructorAndField() throws Exception {
    List<Consumer<AnnotationBuilder>> entries =
        ImmutableList.of(
            b -> buildUsesReflectionToConstructAnnotated(b, ClassAnno1.class, null, null),
            b ->
                buildUsesReflectionToConstructAnnotated(
                    b, ClassAnno2.class.getTypeName(), null, KeptClass.class),
            b ->
                buildUsesReflectionToConstructAnnotated(b, ClassAnno1.class, CtorAnno1.class, null),
            b ->
                buildUsesReflectionToConstructAnnotated(
                    b, null, CtorAnno2.class.getTypeName(), KeptClass.class.getTypeName()));
    List<ExpectedConstructAnnotatedSpec> expectedSpecs =
        ImmutableList.of(
            new ExpectedConstructAnnotatedSpec(ClassAnno1.class, null, null, true),
            new ExpectedConstructAnnotatedSpec(ClassAnno2.class, null, KeptClass.class, true),
            new ExpectedConstructAnnotatedSpec(ClassAnno1.class, CtorAnno1.class, null, true),
            new ExpectedConstructAnnotatedSpec(null, CtorAnno2.class, KeptClass.class, true));

    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToConstructAnnotatedMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder -> buildUsesReflectionToConstructAnnotatedMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_METHOD_FOO, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder -> buildUsesReflectionToConstructAnnotatedMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder -> buildUsesReflectionToConstructAnnotatedMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_FIELD_BAR, expectedSpecs));
  }

  @Test
  public void testInvalidMissingAnnotationFilters() throws Exception {
    List<byte[]> invalidInputs =
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToConstructAnnotated(builder, null, null, null)),
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToConstructAnnotated(builder, null, null, KeptClass.class)),
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder -> buildUsesReflectionToConstructAnnotated(builder, null, null, null)),
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToConstructAnnotated(
                        builder, null, null, KeptClass.class.getTypeName())));
    for (byte[] bytes : invalidInputs) {
      KeepAnnotationParserException error =
          assertThrows(
              KeepAnnotationParserException.class,
              () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
      assertThat(error.getMessage(), containsString("classAnnotatedBy"));
      assertThat(error.getMessage(), containsString("classAnnotatedByName"));
      assertThat(error.getMessage(), containsString("constructorAnnotatedBy"));
      assertThat(error.getMessage(), containsString("constructorAnnotatedByName"));
    }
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
                        Reference.classFromClass(UsesReflectionToConstructAnnotated.class))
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
  public void testInvalidMutuallyExclusiveConstructorAnnotatedBy() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToConstructAnnotated.class))
                    .setField("constructorAnnotatedBy", CtorAnno1.class)
                    .setField("constructorAnnotatedByName", CtorAnno1.class.getTypeName()));
    KeepAnnotationParserException error =
        assertThrows(
            KeepAnnotationParserException.class,
            () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    assertThat(error.getMessage(), containsString("Mutually exclusive"));
    assertThat(error.getMessage(), containsString("constructorAnnotatedBy"));
    assertThat(error.getMessage(), containsString("constructorAnnotatedByName"));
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
                        Reference.classFromClass(UsesReflectionToConstructAnnotated.class))
                    .setField("classAnnotatedBy", ClassAnno1.class)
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
    for (String badProperty : ImmutableList.of("unknownProperty", "methodName", "fieldName")) {
      byte[] bytes =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToConstructAnnotated.class))
                      .setField("classAnnotatedBy", ClassAnno1.class)
                      .setField(badProperty, "foo"));
      assertThrows(
          KeepAnnotationParserException.class,
          () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    }
    for (String badArrayProperty :
        ImmutableList.of("unknownArray", "parameterTypes", "parameterTypeNames")) {
      byte[] badArray =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToConstructAnnotated.class))
                      .setField("classAnnotatedBy", ClassAnno1.class)
                      .setArray(badArrayProperty, "foo"));
      assertThrows(
          KeepAnnotationParserException.class,
          () -> testExtractedRules(ImmutableList.of(badArray), ExpectedRules.builder().build()));
    }
  }

  @Target(ElementType.TYPE)
  @Retention(RetentionPolicy.RUNTIME)
  @interface ClassAnno1 {}

  @Target(ElementType.TYPE)
  @Retention(RetentionPolicy.RUNTIME)
  @interface ClassAnno2 {}

  @Target(ElementType.CONSTRUCTOR)
  @Retention(RetentionPolicy.RUNTIME)
  @interface CtorAnno1 {}

  @Target(ElementType.CONSTRUCTOR)
  @Retention(RetentionPolicy.RUNTIME)
  @interface CtorAnno2 {}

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

  @ClassAnno1
  @ClassAnno2
  static class KeptClass {
    @CtorAnno1
    @CtorAnno2
    public KeptClass() {}

    @CtorAnno1
    public KeptClass(int i, String s) {}
  }
}
