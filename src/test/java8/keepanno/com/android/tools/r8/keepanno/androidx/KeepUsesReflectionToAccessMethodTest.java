// Copyright (c) 2025, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.androidx;

import static com.android.tools.r8.ToolHelper.getFilesInTestFolderRelativeToClass;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import androidx.annotation.keep.UsesReflectionToAccessMethod;
import com.android.tools.r8.ToolHelper.DexVm.Version;
import com.android.tools.r8.keepanno.asm.KeepEdgeReader;
import com.android.tools.r8.keepanno.ast.KeepAnnotationParserException;
import com.android.tools.r8.keepanno.ast.KeepDeclaration;
import com.android.tools.r8.references.Reference;
import com.android.tools.r8.transformers.ClassFileTransformer.AnnotationBuilder;
import com.android.tools.r8.transformers.ClassFileTransformer.AnnotationContentBuilder;
import com.android.tools.r8.transformers.ClassFileTransformer.FieldPredicate;
import com.android.tools.r8.transformers.ClassFileTransformer.MethodPredicate;
import com.android.tools.r8.utils.DescriptorUtils;
import com.android.tools.r8.utils.internal.StringUtils;
import com.google.common.collect.ImmutableList;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.objectweb.asm.Type;

@RunWith(Parameterized.class)
public class KeepUsesReflectionToAccessMethodTest extends KeepAnnoTestExtractedRulesBase {

  @Parameterized.Parameters(name = "{0}, {1}")
  public static Collection<Object[]> data() {
    // Test with Android 14, which has `java.lang.ClassValue` to avoid having to deal with R8
    // missing class warnings for tests using the kotlin-reflect library.
    return buildParameters(
        createParameters(
            getTestParameters()
                .withDexRuntime(Version.V14_0_0)
                .withDefaultCfRuntime()
                .withMaximumApiLevel()
                .build()),
        getKotlinTestParameters().withLatestCompiler().build());
  }

  private static Collection<Path> getKotlinSources() {
    try {
      return Stream.concat(
              getFilesInTestFolderRelativeToClass(
                  KeepUsesReflectionToAccessMethodTest.class, "kt", "Methods.kt")
                  .stream(),
              getFilesInTestFolderRelativeToClass(
                  KeepUsesReflectionToAccessMethodTest.class,
                  "kt",
                  "MethodsWithDefaultArguments.kt")
                  .stream())
          .collect(Collectors.toList());
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  @BeforeClass
  public static void beforeClass() throws Exception {
    compilationResults = getCompileMemoizerWithKeepAnnoLib(getKotlinSources());
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass,
      String conditionMembers,
      boolean includeSubclasses,
      List<String> consequentMembers) {
    Consumer<ExpectedKeepRule.Builder> setCondition =
        b -> {
          b.setConditionClass(conditionClass);
          if (conditionMembers != null) {
            b.setConditionMembers(conditionMembers);
          }
        };
    ExpectedRules.Builder builder = ExpectedRules.builder();
    for (String consequentMember : consequentMembers) {
      builder.add(
          ExpectedKeepRule.builder()
              .apply(setCondition)
              .setKeepVariant("-keepclasseswithmembers")
              .setConsequentClass(KeptClass.class)
              .setConsequentMembers(consequentMember)
              .build());
      if (includeSubclasses) {
        builder.add(
            ExpectedKeepRule.builder()
                .apply(setCondition)
                .setKeepVariant("-keepclasseswithmembers")
                .setConsequentExtendsClass(KeptClass.class)
                .setConsequentMembers(consequentMember)
                .build());
      }
    }
    return builder.build();
  }

  private static ExpectedRules getExpectedRulesJava(
      Class<?> conditionClass, boolean includeSubclasses, List<String> consequentMembers) {
    return getExpectedRulesJava(conditionClass, null, includeSubclasses, consequentMembers);
  }

  private static ExpectedRules getExpectedRulesKotlin(
      String conditionClass,
      boolean includeSubclasses,
      String conditionMembers,
      String consequentClass,
      List<String> consequentMembers) {
    Consumer<ExpectedKeepRule.Builder> setCondition =
        b -> b.setConditionClass(conditionClass).setConditionMembers(conditionMembers);
    ExpectedRules.Builder builder = ExpectedRules.builder();
    for (String consequentMember : consequentMembers) {
      builder.add(
          ExpectedKeepRule.builder()
              .apply(setCondition)
              .setKeepVariant("-keepclasseswithmembers")
              .setConsequentClass(consequentClass)
              .setConsequentMembers(consequentMember)
              .build());
      if (true) {
        builder.add(
            ExpectedKeepRule.builder()
                .apply(setCondition)
                .setKeepVariant("-keepclasseswithmembers")
                .setConsequentExtendsClass(consequentClass)
                .setConsequentMembers(consequentMember)
                .build());
      }
    }
    return builder.build();
  }

  private static void buildUsesReflectionToAccessMethod(
      AnnotationBuilder builder, Object clazz, String methodName, Class<?>... parameterTypes) {
    AnnotationContentBuilder ab =
        builder.setAnnotationClass(Reference.classFromClass(UsesReflectionToAccessMethod.class));
    if (clazz instanceof String) {
      ab.setField("className", clazz);
    } else {
      assert clazz instanceof Class<?> || clazz instanceof Type;
      ab.setField("classConstant", clazz);
    }
    ab.setField("methodName", methodName);
    // No parameterTypes or parameterTypeNames means any method.
    if (parameterTypes != null && parameterTypes.length > 0) {
      ab.setArray("parameterTypes", (Object[]) parameterTypes);
    }
    // No returnType or returnTypeName means any return type.
  }

  private static void buildUsesReflectionToAccessMethodMultiple(
      AnnotationBuilder builder, Object clazz) {
    builder
        .setAnnotationClass(
            Reference.classFromBinaryName(
                Reference.classFromClass(UsesReflectionToAccessMethod.class).getBinaryName()
                    + "$Container"))
        .buildArray(
            "value",
            builder1 ->
                builder1
                    .setAnnotationField(
                        null,
                        builder2 ->
                            buildUsesReflectionToAccessMethod(builder2, clazz, "m", int.class))
                    .setAnnotationField(
                        null,
                        builder3 ->
                            buildUsesReflectionToAccessMethod(
                                builder3, clazz, "m", int.class, long.class))
                    .setAnnotationField(
                        null,
                        builder4 ->
                            buildUsesReflectionToAccessMethod(
                                builder4, clazz, "m", String.class, String.class, String.class)));
  }

  @Test
  public void testAnyReturnTypeAndAnyParametersAnnotationOnClass() throws Exception {
    testExtractedRulesAndRunJava(
        ClassWithAnnotation.class,
        ImmutableList.of(KeptClass.class),
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToAccessMethod(builder, KeptClass.class, "m"))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            true,
            ImmutableList.of("{ *** m(...); }", "{ *** m$default(...); }")),
        StringUtils.lines("4"));
  }

  @Test
  public void testAnyReturnTypeAndAnyParametersAnnotationOnMethod() throws Exception {
    testExtractedRulesAndRunJava(
        ClassWithAnnotation.class,
        ImmutableList.of(KeptClass.class),
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder -> buildUsesReflectionToAccessMethod(builder, KeptClass.class, "m"))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            "{ void foo(java.lang.Class); }",
            true,
            ImmutableList.of("{ *** m(...); }", "{ *** m$default(...); }")),
        StringUtils.lines("4"));
  }

  @Test
  public void testAnyReturnTypeAndIntParameterAnnotationOnMethod() throws Exception {
    testExtractedRulesAndRunJava(
        ClassWithAnnotation.class,
        ImmutableList.of(KeptClass.class),
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessMethod(builder, KeptClass.class, "m", int.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            "{ void foo(java.lang.Class); }",
            true,
            ImmutableList.of("{ *** m(int); }", "{ *** m$default(...); }")),
        parameters.isReference() ? StringUtils.lines("4") : StringUtils.lines("1"));
  }

  @Test
  public void testAnyReturnTypeAndMultipleParameterListsAnnotatedOnClass() throws Exception {
    testExtractedRulesAndRunJava(
        ClassWithAnnotation.class,
        ImmutableList.of(KeptClass.class),
        ImmutableList.of(
            setAnnotationOnClass(
                ClassWithAnnotation.class,
                builder -> buildUsesReflectionToAccessMethodMultiple(builder, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            true,
            ImmutableList.of(
                "{ *** m(int); }",
                "{ *** m(int, long); }",
                "{ *** m(java.lang.String, java.lang.String, java.lang.String); }",
                "{ *** m$default(...); }")),
        parameters.isReference() ? StringUtils.lines("4") : StringUtils.lines("3"));
  }

  @Test
  public void testAnyReturnTypeAndMultipleParameterListsAnnotatedOnMethod() throws Exception {
    testExtractedRulesAndRunJava(
        ClassWithAnnotation.class,
        ImmutableList.of(KeptClass.class),
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder -> buildUsesReflectionToAccessMethodMultiple(builder, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            "{ void foo(java.lang.Class); }",
            true,
            ImmutableList.of(
                "{ *** m(int); }",
                "{ *** m(int, long); }",
                "{ *** m(java.lang.String, java.lang.String, java.lang.String); }",
                "{ *** m$default(...); }")),
        parameters.isReference() ? StringUtils.lines("4") : StringUtils.lines("3"));
  }

  @Test
  public void testAnyReturnTypeAndMultipleParameterListsAnnotatedOnField() throws Exception {
    testExtractedRulesAndRunJava(
        ClassWithAnnotation.class,
        ImmutableList.of(KeptClass.class),
        ImmutableList.of(
            setAnnotationOnField(
                ClassWithAnnotation.class,
                FieldPredicate.onName("bar"),
                builder -> buildUsesReflectionToAccessMethodMultiple(builder, KeptClass.class))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            "{ int bar; }",
            true,
            ImmutableList.of(
                "{ *** m(int); }",
                "{ *** m(int, long); }",
                "{ *** m(java.lang.String, java.lang.String, java.lang.String); }",
                "{ *** m$default(...); }")),
        parameters.isReference() ? StringUtils.lines("4") : StringUtils.lines("3"));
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
                            Reference.classFromClass(UsesReflectionToAccessMethod.class))
                        .setField("classConstant", KeptClass.class)
                        .setField("methodName", "m")
                        .setField("includeSubclasses", false))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            "{ void foo(java.lang.Class); }",
            false,
            ImmutableList.of("{ *** m(...); }", "{ *** m$default(...); }")));
  }

  @Test
  public void testPrimitiveTypesAsTypeName() throws Exception {
    testExtractedRules(
        ImmutableList.of(
            setAnnotationOnMethod(
                ClassWithAnnotation.class,
                MethodPredicate.onName("foo"),
                builder ->
                    builder
                        .setAnnotationClass(
                            Reference.classFromClass(UsesReflectionToAccessMethod.class))
                        .setField("classConstant", KeptClass.class)
                        .setField("methodName", "m")
                        .setArray(
                            "parameterTypeNames",
                            "boolean",
                            "byte",
                            "short",
                            "int",
                            "long",
                            "float",
                            "double",
                            "char",
                            "Boolean",
                            "Byte",
                            "Short",
                            "Int",
                            "Long",
                            "Float",
                            "Double",
                            "Char")
                        .setField("returnTypeName", "kotlin.Unit"))),
        getExpectedRulesJava(
            ClassWithAnnotation.class,
            "{ void foo(java.lang.Class); }",
            true,
            ImmutableList.of(
                "{ void m(boolean, byte, short, int, long, float, double, char, boolean, byte,"
                    + " short, int, long, float, double, char); }",
                "{ void m$default(...); }")));
  }

  @Test
  public void testAnyReturnTypeAndAnyParametersKotlin() throws Exception {
    testExtractedRulesAndRunKotlin(
        compilationResults,
        (classReference, classFileBytes) ->
            setAnnotationOnMethod(
                classReference,
                classFileBytes,
                Reference.classFromTypeName("com.android.tools.r8.keepanno.androidx.kt.Methods"),
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessMethod(
                        builder,
                        Type.getType(
                            DescriptorUtils.javaTypeToDescriptor(
                                "com.android.tools.r8.keepanno.androidx.kt.MethodsKeptClass")),
                        "m")),
        "com.android.tools.r8.keepanno.androidx.kt.MethodsKt",
        getExpectedRulesKotlin(
            "com.android.tools.r8.keepanno.androidx.kt.Methods",
            true,
            "{ void foo(kotlin.reflect.KClass); }",
            "com.android.tools.r8.keepanno.androidx.kt.MethodsKeptClass",
            ImmutableList.of("{ *** m(...); }", "{ *** m$default(...); }")),
        StringUtils.lines("4"));
  }

  @Test
  public void testAnyReturnTypeAndIntParameterKotlin() throws Exception {
    testExtractedRulesAndRunKotlin(
        compilationResults,
        (classReference, classFileBytes) ->
            setAnnotationOnMethod(
                classReference,
                classFileBytes,
                Reference.classFromTypeName("com.android.tools.r8.keepanno.androidx.kt.Methods"),
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessMethod(
                        builder,
                        Type.getType(
                            DescriptorUtils.javaTypeToDescriptor(
                                "com.android.tools.r8.keepanno.androidx.kt.MethodsKeptClass")),
                        "m",
                        int.class)),
        "com.android.tools.r8.keepanno.androidx.kt.MethodsKt",
        getExpectedRulesKotlin(
            "com.android.tools.r8.keepanno.androidx.kt.Methods",
            true,
            "{ void foo(kotlin.reflect.KClass); }",
            "com.android.tools.r8.keepanno.androidx.kt.MethodsKeptClass",
            ImmutableList.of("{ *** m(int); }", "{ *** m$default(...); }")),
        r ->
            r.assertSuccessWithOutput(
                parameters.isReference() ? StringUtils.lines("4") : StringUtils.lines("1")));
  }

  @Test
  public void testAnyReturnTypeAndMultipleParameterListsKotlin() throws Exception {
    testExtractedRules(
        compilationResults,
        (classReference, classFileBytes) ->
            setAnnotationOnMethod(
                classReference,
                classFileBytes,
                Reference.classFromTypeName("com.android.tools.r8.keepanno.androidx.kt.Methods"),
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessMethodMultiple(
                        builder,
                        Type.getType(
                            DescriptorUtils.javaTypeToDescriptor(
                                "com.android.tools.r8.keepanno.androidx.kt.MethodsKeptClass")))),
        getExpectedRulesKotlin(
            "com.android.tools.r8.keepanno.androidx.kt.Methods",
            true,
            "{ void foo(kotlin.reflect.KClass); }",
            "com.android.tools.r8.keepanno.androidx.kt.MethodsKeptClass",
            ImmutableList.of(
                "{ *** m(int); }",
                "{ *** m(int, long); }",
                "{ *** m(java.lang.String, java.lang.String, java.lang.String); }",
                "{ *** m$default(...); }")));
  }

  @Test
  public void testDefaultArgumentsKotlinAllSignatures() throws Exception {
    // TODO(b/323816623): With native interpretation kotlin.Metadata still gets stripped
    assumeFalse(parameters.isNativeR8());
    testExtractedRulesAndRunKotlin(
        compilationResults,
        (classReference, classFileBytes) ->
            setAnnotationOnMethod(
                classReference,
                classFileBytes,
                Reference.classFromTypeName(
                    "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArguments"),
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessMethod(
                        builder,
                        Type.getType(
                            DescriptorUtils.javaTypeToDescriptor(
                                "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArgumentsKeptClass")),
                        "m")),
        "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArgumentsKt",
        getExpectedRulesKotlin(
            "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArguments",
            true,
            "{ void foo(); }",
            "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArgumentsKeptClass",
            ImmutableList.of("{ *** m(...); }", "{ *** m$default(...); }")),
        b -> b.assertSuccessWithOutput(StringUtils.lines("3", "4", "5", "6", "7")));
  }

  @Test
  public void testDefaultArgumentsKotlinSpecificSignature() throws Exception {
    // TODO(b/323816623): With native interpretation kotlin.Metadata still gets stripped
    assumeFalse(parameters.isNativeR8());
    testExtractedRulesAndRunKotlin(
        compilationResults,
        (classReference, classFileBytes) ->
            setAnnotationOnMethod(
                classReference,
                classFileBytes,
                Reference.classFromTypeName(
                    "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArguments"),
                MethodPredicate.onName("foo"),
                builder ->
                    buildUsesReflectionToAccessMethod(
                        builder,
                        Type.getType(
                            DescriptorUtils.javaTypeToDescriptor(
                                "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArgumentsKeptClass")),
                        "m",
                        int.class,
                        int.class)),
        "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArgumentsKt",
        getExpectedRulesKotlin(
            "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArguments",
            true,
            "{ void foo(); }",
            "com.android.tools.r8.keepanno.androidx.kt.MethodsWithDefaultArgumentsKeptClass",
            ImmutableList.of("{ *** m(int, int); }", "{ *** m$default(...); }")),
        // TODO(b/392865072): Should be:
        r -> r.assertSuccessWithOutput(StringUtils.lines("3", "4", "5", "6", "7")));
  }

  @Test
  public void testInvalidBothClassConstantAndClassName() throws Exception {
    // TODO(b/587855480): Extend error handling scope.
    assumeTrue(parameters.isExtractRules());
    assumeFalse(parameters.isPG());
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToAccessMethod.class))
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
  public void testInvalidBothReturnTypeAndReturnTypeName() throws Exception {
    // TODO(b/587855480): Extend error handling scope.
    assumeTrue(parameters.isExtractRules());
    assumeFalse(parameters.isPG());
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToAccessMethod.class))
                    .setField("classConstant", KeptClass.class)
                    .setField("methodName", "m")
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

  private static void assertSameKeepEdgeBindings(byte[] expectedBytes, byte[] actualBytes) {
    List<KeepDeclaration> expectedDecls = KeepEdgeReader.readKeepEdges(expectedBytes);
    List<KeepDeclaration> actualDecls = KeepEdgeReader.readKeepEdges(actualBytes);
    assertEquals(1, expectedDecls.size());
    assertEquals(1, actualDecls.size());
    Map<String, String> expectedBindings = new TreeMap<>();
    expectedDecls
        .get(0)
        .asKeepEdge()
        .getBindings()
        .forEach(
            (symbol, item) ->
                expectedBindings.put(symbol.toString(), item.buildItemProto().toString()));
    Map<String, String> actualBindings = new TreeMap<>();
    actualDecls
        .get(0)
        .asKeepEdge()
        .getBindings()
        .forEach(
            (symbol, item) ->
                actualBindings.put(symbol.toString(), item.buildItemProto().toString()));
    assertEquals(expectedBindings, actualBindings);
  }

  @Test
  public void testArrayReturnTypeNameMatchesReturnType() throws Exception {
    assumeTrue(parameters.isExtractRules());
    assumeFalse(parameters.isPG());
    Class<?>[] arrayClasses = new Class<?>[] {int[].class, long[][].class, String[].class};
    String[] arrayTypeNames = new String[] {"int[]", "long[][]", "java.lang.String[]"};
    for (int i = 0; i < arrayClasses.length; i++) {
      Class<?> arrayClass = arrayClasses[i];
      String arrayTypeName = arrayTypeNames[i];
      byte[] withConstant =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToAccessMethod.class))
                      .setField("classConstant", KeptClass.class)
                      .setField("methodName", "m")
                      .setField("returnType", arrayClass));
      byte[] withName =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToAccessMethod.class))
                      .setField("classConstant", KeptClass.class)
                      .setField("methodName", "m")
                      .setField("returnTypeName", arrayTypeName));
      assertSameKeepEdgeBindings(withConstant, withName);
    }
  }

  @Test
  public void testParameterTypeNamesMatchParameterTypes() throws Exception {
    assumeTrue(parameters.isExtractRules());
    assumeFalse(parameters.isPG());
    Object[] paramTypes =
        new Object[] {int[].class, long[][].class, String[].class, Type.getType("Lkotlin/Unit;")};
    String[] paramTypeNames =
        new String[] {"int[]", "long[][]", "java.lang.String[]", "kotlin.Unit"};
    for (int i = 0; i < paramTypes.length; i++) {
      Object paramType = paramTypes[i];
      String paramTypeName = paramTypeNames[i];
      byte[] withConstant =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToAccessMethod.class))
                      .setField("classConstant", KeptClass.class)
                      .setField("methodName", "m")
                      .setArray("parameterTypes", paramType));
      byte[] withName =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToAccessMethod.class))
                      .setField("classConstant", KeptClass.class)
                      .setField("methodName", "m")
                      .setArray("parameterTypeNames", paramTypeName));
      assertSameKeepEdgeBindings(withConstant, withName);
    }
  }

  @Test
  public void testInvalidParameterTypeNames() throws Exception {
    assumeTrue(parameters.isExtractRules());
    assumeFalse(parameters.isPG());
    for (Object[] invalidTypeNames :
        ImmutableList.of(
            new Object[] {"void"},
            new Object[] {"]"},
            new Object[] {"[]"},
            new Object[] {"int]"},
            new Object[] {"void[]"},
            new Object[] {"int", ""})) {
      byte[] bytes =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToAccessMethod.class))
                      .setField("classConstant", KeptClass.class)
                      .setField("methodName", "m")
                      .setArray("parameterTypeNames", invalidTypeNames));
      assertThrows(
          KeepAnnotationParserException.class,
          () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
    }
  }

  @Test
  public void testInvalidReturnTypeName() throws Exception {
    assumeTrue(parameters.isExtractRules());
    assumeFalse(parameters.isPG());
    for (String invalidTypeName : ImmutableList.of("]", "[]", "int]", "void[]")) {
      byte[] bytes =
          setAnnotationOnMethod(
              ClassWithAnnotation.class,
              MethodPredicate.onName("foo"),
              builder ->
                  builder
                      .setAnnotationClass(
                          Reference.classFromClass(UsesReflectionToAccessMethod.class))
                      .setField("classConstant", KeptClass.class)
                      .setField("methodName", "m")
                      .setField("returnTypeName", invalidTypeName));
      KeepAnnotationParserException error =
          assertThrows(
              KeepAnnotationParserException.class,
              () -> testExtractedRules(ImmutableList.of(bytes), ExpectedRules.builder().build()));
      assertThat(error.getMessage(), containsString("Invalid type"));
    }
  }

  @Test
  public void testInvalidBothParameterTypesAndParameterTypeNames() throws Exception {
    // TODO(b/587855480): Extend error handling scope.
    assumeTrue(parameters.isExtractRules());
    assumeFalse(parameters.isPG());
    byte[] bytes =
        setAnnotationOnMethod(
            ClassWithAnnotation.class,
            MethodPredicate.onName("foo"),
            builder ->
                builder
                    .setAnnotationClass(
                        Reference.classFromClass(UsesReflectionToAccessMethod.class))
                    .setField("classConstant", KeptClass.class)
                    .setField("methodName", "m")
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

  // Test class without annotation to be used by multiple tests inserting annotations using a
  // transformer.
  static class ClassWithAnnotation {

    public int bar;

    public void foo(Class<KeptClass> clazz) throws Exception {
      if (clazz != null) {
        System.out.println(clazz.getDeclaredMethods().length + bar);
      }
    }

    public static void main(String[] args) throws Exception {
      ClassWithAnnotation instance = new ClassWithAnnotation();
      instance.bar = args.length == 0 ? 0 : 1;
      instance.foo(System.nanoTime() > 0 ? KeptClass.class : null);
    }
  }

  static class KeptClass {
    public void m() {}

    public void m(int i) {}

    public void m(int i, long l) {}

    public void m(String s1, String s2, String s3) {}
  }
}
