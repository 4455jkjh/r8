// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.androidx;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import androidx.annotation.keep.Unspecified;
import androidx.annotation.keep.UsesReflectionToAccessAnnotatedMethod;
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
public class KeepUsesReflectionToAccessAnnotatedMethodTest extends KeepAnnoTestExtractedRulesBase {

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

  private static final class ExpectedAccessAnnotatedMethodSpec {
    final String methodAnnotatedBy;
    final String classAnnotatedBy;
    final String targetClass;
    final boolean includeSubclasses;

    ExpectedAccessAnnotatedMethodSpec(
        Class<?> methodAnnotatedBy,
        Class<?> classAnnotatedBy,
        Class<?> targetClass,
        boolean includeSubclasses) {
      this.methodAnnotatedBy = methodAnnotatedBy.getTypeName();
      this.classAnnotatedBy = classAnnotatedBy != null ? classAnnotatedBy.getTypeName() : null;
      this.targetClass = targetClass != null ? targetClass.getTypeName() : null;
      this.includeSubclasses = includeSubclasses;
    }

    String getConsequentMember() {
      return "{ @" + methodAnnotatedBy + " !constructor *** *(...); }";
    }
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass,
      String conditionMembers,
      List<ExpectedAccessAnnotatedMethodSpec> specs) {
    Consumer<ExpectedKeepRule.Builder> setCondition =
        b -> {
          b.setConditionClass(conditionClass);
          if (conditionMembers != null) {
            b.setConditionMembers(conditionMembers);
          }
        };
    ExpectedRules.Builder builder = ExpectedRules.builder();
    for (ExpectedAccessAnnotatedMethodSpec spec : specs) {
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
      Class<?> methodAnnotatedBy,
      Class<?> classAnnotatedBy,
      Class<?> targetClass,
      boolean includeSubclasses) {
    return getExpectedRulesJava(
        conditionClass,
        conditionMembers,
        ImmutableList.of(
            new ExpectedAccessAnnotatedMethodSpec(
                methodAnnotatedBy, classAnnotatedBy, targetClass, includeSubclasses)));
  }

  private static void buildUsesReflectionToAccessAnnotatedMethod(
      AnnotationBuilder builder,
      Object methodAnnotatedBy,
      Object classAnnotatedBy,
      Object targetClass) {
    AnnotationContentBuilder ab =
        builder.setAnnotationClass(
            Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class));
    if (methodAnnotatedBy instanceof String) {
      ab.setField("methodAnnotatedByName", methodAnnotatedBy);
    } else if (methodAnnotatedBy != null) {
      assertTrue(methodAnnotatedBy instanceof Class<?> || methodAnnotatedBy instanceof Type);
      ab.setField("methodAnnotatedBy", methodAnnotatedBy);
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

  private static void buildUsesReflectionToAccessAnnotatedMethodMultiple(
      AnnotationBuilder builder, List<Consumer<AnnotationBuilder>> entries) {
    builder
        .setAnnotationClass(
            Reference.classFromBinaryName(
                Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class)
                        .getBinaryName()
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
  public void testMethodAnnotatedByOnlyOnAllTargets() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, MethodAnno1.class, null, null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, MethodAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, MethodAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, MethodAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, MethodAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_NO_ARGS_INIT,
            MethodAnno1.class,
            null,
            null,
            true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                intConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, MethodAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_INT_INIT, MethodAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, MethodAnno1.class, null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_FIELD_BAR, MethodAnno1.class, null, null, true));
  }

  @Test
  public void testMethodAnnotatedByNameOnly() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, MethodAnno1.class.getTypeName(), null, null))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, MethodAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, MethodAnno1.class.getTypeName(), null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, MethodAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, MethodAnno1.class.getTypeName(), null, null))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_FIELD_BAR, MethodAnno1.class, null, null, true));
  }

  @Test
  public void testMethodAnnotatedByWithClassAnnotatedByCombinations() throws Exception {
    List<Object> methodAnnos = ImmutableList.of(MethodAnno1.class, MethodAnno1.class.getTypeName());
    List<Object> classAnnos = ImmutableList.of(ClassAnno1.class, ClassAnno1.class.getTypeName());
    for (Object methodAnno : methodAnnos) {
      for (Object classAnno : classAnnos) {
        testExtractedRules(
            ImmutableList.of(
                setAnnotationOnMethod(
                    ClassWithAnnotation.class,
                    MethodPredicate.onName("foo"),
                    builder ->
                        buildUsesReflectionToAccessAnnotatedMethod(
                            builder, methodAnno, classAnno, null))),
            getExpectedRulesJava(
                ClassWithAnnotation.class,
                CONDITION_METHOD_FOO,
                MethodAnno1.class,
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
                      buildUsesReflectionToAccessAnnotatedMethod(
                          builder, MethodAnno1.class, null, targetClass))),
          getExpectedRulesJava(
              ClassWithAnnotation.class,
              CONDITION_METHOD_FOO,
              MethodAnno1.class,
              null,
              KeptClass.class,
              true));
      testExtractedRules(
          ImmutableList.of(
              setAnnotationOnMethod(
                  ClassWithAnnotation.class,
                  MethodPredicate.onName("foo"),
                  builder ->
                      buildUsesReflectionToAccessAnnotatedMethod(
                          builder, MethodAnno1.class, ClassAnno1.class, targetClass))),
          getExpectedRulesJava(
              ClassWithAnnotation.class,
              CONDITION_METHOD_FOO,
              MethodAnno1.class,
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
                            Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class))
                        .setField("methodAnnotatedBy", MethodAnno1.class)
                        .setField("classAnnotatedBy", ClassAnno1.class)
                        .setField("classConstant", KeptClass.class)
                        .setField("includeSubclasses", false))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            MethodAnno1.class,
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
                            Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class))
                        .setField("methodAnnotatedBy", MethodAnno1.class)
                        .setField("methodAnnotatedByName", "")
                        .setField("classAnnotatedBy", Unspecified.class)
                        .setField("classAnnotatedByName", "")
                        .setField("classConstant", Unspecified.class)
                        .setField("className", ""))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, MethodAnno1.class, null, null, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class))
                        .setField("methodAnnotatedBy", Unspecified.class)
                        .setField("methodAnnotatedByName", MethodAnno1.class.getTypeName())
                        .setField("classAnnotatedBy", ClassAnno1.class)
                        .setField("classAnnotatedByName", "")
                        .setField("classConstant", KeptClass.class)
                        .setField("className", ""))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            CONDITION_METHOD_FOO,
            MethodAnno1.class,
            ClassAnno1.class,
            KeptClass.class,
            true));
  }

  @Test
  public void testMultipleAnnotationsOnClassMethodConstructorAndField() throws Exception {
    List<Consumer<AnnotationBuilder>> entries =
        ImmutableList.of(
            b -> buildUsesReflectionToAccessAnnotatedMethod(b, MethodAnno1.class, null, null),
            b ->
                buildUsesReflectionToAccessAnnotatedMethod(
                    b, MethodAnno2.class.getTypeName(), ClassAnno1.class, null),
            b ->
                buildUsesReflectionToAccessAnnotatedMethod(
                    b, MethodAnno1.class, ClassAnno2.class.getTypeName(), KeptClass.class));
    List<ExpectedAccessAnnotatedMethodSpec> expectedSpecs =
        ImmutableList.of(
            new ExpectedAccessAnnotatedMethodSpec(MethodAnno1.class, null, null, true),
            new ExpectedAccessAnnotatedMethodSpec(MethodAnno2.class, ClassAnno1.class, null, true),
            new ExpectedAccessAnnotatedMethodSpec(
                MethodAnno1.class, ClassAnno2.class, KeptClass.class, true));

    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToAccessAnnotatedMethodMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder -> buildUsesReflectionToAccessAnnotatedMethodMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_METHOD_FOO, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder -> buildUsesReflectionToAccessAnnotatedMethodMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder -> buildUsesReflectionToAccessAnnotatedMethodMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_FIELD_BAR, expectedSpecs));
  }

  @Test
  public void testInvalidMissingMethodAnnotatedBy() throws Exception {
    List<byte[]> invalidInputs =
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToAccessAnnotatedMethod(builder, null, null, null)),
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, null, ClassAnno1.class, null)),
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, null, ClassAnno1.class, KeptClass.class)),
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder ->
                    buildUsesReflectionToAccessAnnotatedMethod(
                        builder, null, null, KeptClass.class.getTypeName())));
    for (byte[] bytes : invalidInputs) {
      KeepAnnotationParserException error =
          assertThrows(
              KeepAnnotationParserException.class,
              () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
      assertThat(
          error.getMessage(),
          containsString("Expected one of 'methodAnnotatedBy' or 'methodAnnotatedByName'"));
    }
  }

  @Test
  public void testInvalidMutuallyExclusiveMethodAnnotatedBy() throws Exception {
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class))
                    .setField("methodAnnotatedBy", MethodAnno1.class)
                    .setField("methodAnnotatedByName", MethodAnno1.class.getTypeName()));
    KeepAnnotationParserException error =
        assertThrows(
            KeepAnnotationParserException.class,
            () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    assertThat(error.getMessage(), containsString("Mutually exclusive"));
    assertThat(error.getMessage(), containsString("methodAnnotatedBy"));
    assertThat(error.getMessage(), containsString("methodAnnotatedByName"));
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
                        Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class))
                    .setField("methodAnnotatedBy", MethodAnno1.class)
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
                        Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class))
                    .setField("methodAnnotatedBy", MethodAnno1.class)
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
    for (String badProperty : ImmutableList.of("unknownProperty", "methodName", "returnTypeName")) {
      byte[] bytes =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class))
                      .setField("methodAnnotatedBy", MethodAnno1.class)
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
                        Reference.classFromClass(UsesReflectionToAccessAnnotatedMethod.class))
                    .setField("methodAnnotatedBy", MethodAnno1.class)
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

  @Target(ElementType.METHOD)
  @Retention(RetentionPolicy.RUNTIME)
  @interface MethodAnno1 {}

  @Target(ElementType.METHOD)
  @Retention(RetentionPolicy.RUNTIME)
  @interface MethodAnno2 {}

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

  @ClassAnno1
  @ClassAnno2
  static class KeptClass {
    @MethodAnno1
    @MethodAnno2
    public void m() {}

    @MethodAnno1
    public long m(int i, String s) {
      return i;
    }
  }
}
