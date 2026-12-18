// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.androidx;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresentAndNotRenamed;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresentAndRenamed;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import androidx.annotation.keep.Unspecified;
import androidx.annotation.keep.UsesReflectionToReadClassName;
import com.android.tools.r8.R8TestCompileResult;
import com.android.tools.r8.TestRuntime;
import com.android.tools.r8.keepanno.KeepAnno;
import com.android.tools.r8.keepanno.ast.KeepAnnotationParserException;
import com.android.tools.r8.references.MethodReference;
import com.android.tools.r8.references.Reference;
import com.android.tools.r8.transformers.ClassFileTransformer.AnnotationBuilder;
import com.android.tools.r8.transformers.ClassFileTransformer.AnnotationContentBuilder;
import com.android.tools.r8.transformers.ClassFileTransformer.FieldPredicate;
import com.android.tools.r8.transformers.ClassFileTransformer.MethodPredicate;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.google.common.collect.ImmutableList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;

@RunWith(Parameterized.class)
public class KeepUsesReflectionToReadClassNameTest extends KeepAnnoTestExtractedRulesBase {

  private static final String KEEP_VARIANT = "-keep,allowshrinking";
  private static final String FINALIZE_MEMBER = "{ void finalize(); }";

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

  private static final class ExpectedReadClassNameSpec {
    final String targetClass;
    final boolean includeSubclasses;

    ExpectedReadClassNameSpec(Class<?> targetClass, boolean includeSubclasses) {
      this.targetClass = targetClass.getTypeName();
      this.includeSubclasses = includeSubclasses;
    }
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass, String conditionMembers, List<ExpectedReadClassNameSpec> specs) {
    Consumer<ExpectedKeepRule.Builder> setCondition =
        b -> {
          b.setConditionClass(conditionClass);
          if (conditionMembers != null) {
            b.setConditionMembers(conditionMembers);
          }
        };
    ExpectedRules.Builder builder = ExpectedRules.builder();
    for (ExpectedReadClassNameSpec spec : specs) {
      builder.add(
          ExpectedKeepRule.builder()
              .apply(setCondition)
              .setKeepVariant(KEEP_VARIANT)
              .setConsequentClass(spec.targetClass)
              .setConsequentMembers(FINALIZE_MEMBER)
              .build());
      if (spec.includeSubclasses) {
        builder.add(
            ExpectedKeepRule.builder()
                .apply(setCondition)
                .setKeepVariant(KEEP_VARIANT)
                .setConsequentExtendsClass(spec.targetClass)
                .setConsequentMembers(FINALIZE_MEMBER)
                .build());
      }
    }
    return builder.build();
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass,
      String conditionMembers,
      Class<?> targetClass,
      boolean includeSubclasses) {
    return getExpectedRulesJava(
        conditionClass,
        conditionMembers,
        ImmutableList.of(new ExpectedReadClassNameSpec(targetClass, includeSubclasses)));
  }

  private static void buildUsesReflectionToReadClassName(AnnotationBuilder builder, Object clazz) {
    AnnotationContentBuilder ab =
        builder.setAnnotationClass(Reference.classFromClass(UsesReflectionToReadClassName.class));
    if (clazz instanceof String) {
      ab.setField("className", clazz);
    } else if (clazz != null) {
      assertTrue(clazz instanceof Class<?> || clazz instanceof Type);
      ab.setField("classConstant", clazz);
    }
  }

  private static void buildUsesReflectionToReadClassNameMultiple(
      AnnotationBuilder builder, List<Consumer<AnnotationBuilder>> entries) {
    builder
        .setAnnotationClass(
            Reference.classFromBinaryName(
                Reference.classFromClass(UsesReflectionToReadClassName.class).getBinaryName()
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
  public void testClassConstantOnAllTargets() throws Exception {
    assertExtractedOnAllTargets(KeptClass.class);
  }

  @Test
  public void testClassNameOnAllTargets() throws Exception {
    assertExtractedOnAllTargets(KeptClass.class.getTypeName());
  }

  private void assertExtractedOnAllTargets(Object classArg) throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToReadClassName(builder, classArg))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, KeptClass.class, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder -> buildUsesReflectionToReadClassName(builder, classArg))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, KeptClass.class, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder -> buildUsesReflectionToReadClassName(builder, classArg))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, KeptClass.class, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                intConstructorPredicate(ClassWithAnnotation.class),
                builder -> buildUsesReflectionToReadClassName(builder, classArg))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_INT_INIT, KeptClass.class, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder -> buildUsesReflectionToReadClassName(builder, classArg))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_FIELD_BAR, KeptClass.class, true));
  }

  @Test
  public void testIncludeSubclassesFalse() throws Exception {
    for (Object classArg : ImmutableList.of(KeptClass.class, KeptClass.class.getTypeName())) {
      testExtractedRules(
          ImmutableList.of(
              setAnnotationOnMethod(
                  ClassWithAnnotation.class,
                  MethodPredicate.onName("foo"),
                  builder -> {
                    AnnotationContentBuilder ab =
                        builder.setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToReadClassName.class));
                    if (classArg instanceof String) {
                      ab.setField("className", classArg);
                    } else {
                      ab.setField("classConstant", classArg);
                    }
                    ab.setField("includeSubclasses", false);
                  })),
          getExpectedRulesJava(
              ClassWithAnnotation.class, CONDITION_METHOD_FOO, KeptClass.class, false));
    }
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
                            Reference.classFromClass(UsesReflectionToReadClassName.class))
                        .setField("classConstant", Unspecified.class)
                        .setField("className", KeptClass.class.getTypeName()))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, KeptClass.class, true));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToReadClassName.class))
                        .setField("classConstant", KeptClass.class)
                        .setField("className", ""))),
        getExpectedRulesJava(
            ClassWithAnnotation.class, CONDITION_METHOD_FOO, KeptClass.class, true));
  }

  @Test
  public void testMultipleAnnotationsOnClassMethodConstructorAndField() throws Exception {
    List<Consumer<AnnotationBuilder>> entries =
        ImmutableList.of(
            b -> buildUsesReflectionToReadClassName(b, KeptClass.class),
            b -> buildUsesReflectionToReadClassName(b, OtherKeptClass.class.getTypeName()));
    List<ExpectedReadClassNameSpec> expectedSpecs =
        ImmutableList.of(
            new ExpectedReadClassNameSpec(KeptClass.class, true),
            new ExpectedReadClassNameSpec(OtherKeptClass.class, true));

    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToReadClassNameMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, null, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder -> buildUsesReflectionToReadClassNameMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_METHOD_FOO, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                noArgsConstructorPredicate(ClassWithAnnotation.class),
                builder -> buildUsesReflectionToReadClassNameMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_NO_ARGS_INIT, expectedSpecs));
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder -> buildUsesReflectionToReadClassNameMultiple(builder, entries))),
        getExpectedRulesJava(ClassWithAnnotation.class, CONDITION_FIELD_BAR, expectedSpecs));
  }

  @Test
  public void testInvalidMissingClass() throws Exception {
    List<byte[]> invalidCases =
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder -> buildUsesReflectionToReadClassName(builder, null)),
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToReadClassName.class))
                        .setField("classConstant", Unspecified.class)),
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToReadClassName.class))
                        .setField("className", "")),
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToReadClassName.class))
                        .setField("classConstant", Unspecified.class)
                        .setField("className", "")));
    for (byte[] bytes : invalidCases) {
      KeepAnnotationParserException error =
          assertThrows(
              KeepAnnotationParserException.class,
              () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
      assertThat(error.getMessage(), containsString("classConstant"));
      assertThat(error.getMessage(), containsString("className"));
    }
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
                        Reference.classFromClass(UsesReflectionToReadClassName.class))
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
    for (String badProperty :
        ImmutableList.of(
            "unknownProperty",
            "classAnnotatedBy",
            "classAnnotatedByName",
            "methodName",
            "fieldName")) {
      byte[] bytes =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToReadClassName.class))
                      .setField("classConstant", KeptClass.class)
                      .setField(badProperty, "foo"));
      assertThrows(
          KeepAnnotationParserException.class,
          () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    }
    for (String badArrayProperty : ImmutableList.of("unknownArray", "parameterTypes")) {
      byte[] badArray =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToReadClassName.class))
                      .setField("classConstant", KeptClass.class)
                      .setArray(badArrayProperty, "foo"));
      assertThrows(
          KeepAnnotationParserException.class,
          () -> testExtractedRules(ImmutableList.of(badArray), ExpectedRules.builder().build()));
    }
  }

  @Test
  public void testR8PreservesLiveNamesAndShrinksUnused() throws Exception {
    byte[] annotatedMain =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder -> buildUsesReflectionToReadClassName(builder, KeptClass.class));
    StringBuilder extractedRules = new StringBuilder();
    new ClassReader(annotatedMain)
        .accept(
            KeepAnno.createClassVisitorForKeepRulesExtraction(extractedRules::append),
            ClassReader.SKIP_CODE);

    for (boolean direct : ImmutableList.of(true, false)) {
      testForR8(Backend.DEX)
          .addProgramClassFileData(annotatedMain)
          .addProgramClasses(
              KeptClass.class, KeptSubClass.class, UnusedSubClass.class, OtherKeptClass.class)
          .addKeepMainRule(ClassWithAnnotation.class)
          .addKeepRules("-repackageclasses")
          .applyIf(
              direct,
              b ->
                  b.enableExperimentalKeepAnnotations()
                      .apply(rb -> rb.getBuilder().setEnableExperimentalKeepAnnotations(false))
                      .addOptionsModification(o -> o.testing.enableEmbeddedKeepAnnotations = true),
              b -> b.addKeepRules(extractedRules.toString()).allowUnusedDontWarnKeepAnnotations())
          .setMinApi(AndroidApiLevel.B)
          .compile()
          .inspect(
              inspector -> {
                String mode = direct ? "direct" : "rules";
                assertThat(mode, inspector.clazz(KeptClass.class), isPresentAndNotRenamed());
                assertThat(mode, inspector.clazz(KeptSubClass.class), isPresentAndNotRenamed());
                assertThat(mode, inspector.clazz(UnusedSubClass.class), isAbsent());
                assertThat(mode, inspector.clazz(OtherKeptClass.class), isPresentAndRenamed());
              });
    }
  }

  @Test
  public void testR8PreservesInstantiatedLiveNamesAndDoesNotMerge() throws Exception {
    byte[] annotatedMain =
        setAnnotationOnMethod(
            InstantiatedClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder -> buildUsesReflectionToReadClassName(builder, KeptClass.class));
    StringBuilder extractedRules = new StringBuilder();
    new ClassReader(annotatedMain)
        .accept(
            KeepAnno.createClassVisitorForKeepRulesExtraction(extractedRules::append),
            ClassReader.SKIP_CODE);

    for (boolean direct : ImmutableList.of(true, false)) {
      R8TestCompileResult result =
          testForR8(Backend.DEX)
              .addProgramClassFileData(annotatedMain)
              .addProgramClasses(
                  KeptClass.class,
                  KeptSubClass.class,
                  KeptSubClass2.class,
                  UnusedSubClass.class,
                  OtherKeptClass.class)
              .addKeepMainRule(InstantiatedClassWithAnnotation.class)
              .addKeepRules("-repackageclasses")
              .applyIf(
                  direct,
                  b ->
                      b.enableExperimentalKeepAnnotations()
                          .apply(rb -> rb.getBuilder().setEnableExperimentalKeepAnnotations(false))
                          .addOptionsModification(
                              o -> o.testing.enableEmbeddedKeepAnnotations = true),
                  b ->
                      b.addKeepRules(extractedRules.toString())
                          .allowUnusedDontWarnKeepAnnotations())
              .setMinApi(AndroidApiLevel.B)
              .compile()
              .inspect(
                  inspector -> {
                    String mode = direct ? "direct" : "rules";
                    assertThat(mode, inspector.clazz(KeptClass.class), isPresentAndNotRenamed());
                    assertThat(mode, inspector.clazz(KeptSubClass.class), isPresentAndNotRenamed());
                    assertThat(
                        mode, inspector.clazz(KeptSubClass2.class), isPresentAndNotRenamed());
                    assertThat(mode, inspector.clazz(UnusedSubClass.class), isAbsent());
                    assertThat(mode, inspector.clazz(OtherKeptClass.class), isPresentAndRenamed());
                  });
      result
          .run(TestRuntime.getDefaultDexRuntime(), InstantiatedClassWithAnnotation.class)
          .assertSuccessWithOutputThatMatches(containsString(KeptClass.class.getName() + ":"));
      result
          .run(TestRuntime.getDefaultDexRuntime(), InstantiatedClassWithAnnotation.class, "1")
          .assertSuccessWithOutputThatMatches(containsString(KeptSubClass.class.getName() + ":"));
      result
          .run(TestRuntime.getDefaultDexRuntime(), InstantiatedClassWithAnnotation.class, "1", "2")
          .assertSuccessWithOutputThatMatches(containsString(KeptSubClass2.class.getName() + ":"));
    }
  }

  static class InstantiatedClassWithAnnotation {

    public void foo(Object value) {
      System.out.println(value.getClass().getName() + ":" + value.hashCode());
    }

    public static void main(String[] args) {
      InstantiatedClassWithAnnotation instance = new InstantiatedClassWithAnnotation();
      Object value =
          args.length == 0
              ? new KeptClass()
              : (args.length == 1
                  ? new KeptSubClass()
                  : (args.length == 2 ? new KeptSubClass2() : new OtherKeptClass()));
      instance.foo(value);
    }
  }

  static class ClassWithAnnotation {

    public int bar;

    public ClassWithAnnotation() {}

    public ClassWithAnnotation(int x) {
      this.bar = x;
    }

    public void foo(Class<?> clazz) {
      System.out.println(clazz.getName() + ":" + clazz + ":" + bar);
    }

    public static void main(String[] args) {
      ClassWithAnnotation instance = new ClassWithAnnotation();
      instance.bar = args.length;
      Class<?> clazz =
          args.length == 0
              ? KeptClass.class
              : (args.length == 1 ? KeptSubClass.class : OtherKeptClass.class);
      instance.foo(clazz);
    }
  }

  static class KeptClass {}

  static class KeptSubClass extends KeptClass {}

  static class KeptSubClass2 extends KeptClass {}

  static class UnusedSubClass extends KeptClass {}

  static class OtherKeptClass {}
}
