// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.tracereferences;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.DiagnosticsHandler;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.references.ClassReference;
import com.android.tools.r8.references.FieldReference;
import com.android.tools.r8.references.MethodReference;
import com.android.tools.r8.references.Reference;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.internal.StringUtils;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class TraceReferencesCompileTimeAnnotationsTest extends TestBase {

  private static final String RETAIN_PROPERTY = "com.android.tools.r8.retainCompileTimeAnnotations";

  private static final List<Class<?>> TARGET_CLASSES =
      ImmutableList.of(
          ClassRetentionClassAnnotation.class,
          ClassRetentionFieldAnnotation.class,
          ClassRetentionConstructorAnnotation.class,
          ClassRetentionMethodAnnotation.class,
          ClassRetentionParameterAnnotation.class,
          RuntimeAnnotation.class,
          DirectRefClassAnnotation.class,
          ImplementedClassAnnotation.class,
          EnumArg.class,
          ClassArg.class);

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  @Parameter(0)
  public TestParameters parameters;

  static class Consumer implements TraceReferencesConsumer {

    private final Set<ClassReference> tracedTypes = ConcurrentHashMap.newKeySet();
    private final Set<FieldReference> tracedFields = ConcurrentHashMap.newKeySet();
    private final Set<MethodReference> tracedMethods = ConcurrentHashMap.newKeySet();

    @Override
    public void acceptType(TracedClass tracedClass, DiagnosticsHandler handler) {
      assertFalse(tracedClass.isMissingDefinition());
      tracedTypes.add(tracedClass.getReference());
    }

    @Override
    public void acceptField(TracedField tracedField, DiagnosticsHandler handler) {
      assertFalse(tracedField.isMissingDefinition());
      tracedFields.add(tracedField.getReference());
    }

    @Override
    public void acceptMethod(TracedMethod tracedMethod, DiagnosticsHandler handler) {
      assertFalse(tracedMethod.isMissingDefinition());
      tracedMethods.add(tracedMethod.getReference());
    }
  }

  private void runTrace(Path sourceFile, TraceReferencesConsumer consumer) throws Exception {
    testForTraceReferences()
        .addLibraryFiles(ToolHelper.getAndroidJar(AndroidApiLevel.LATEST))
        .addSourceFiles(sourceFile)
        .addTargetClasses(TARGET_CLASSES)
        .setConsumer(consumer)
        .trace();
  }

  private void assertOnlyRuntimeAndCodeReferencesTraced(Path sourceFile) throws Exception {
    Consumer consumer = new Consumer();
    runTrace(sourceFile, consumer);
    assertEquals(
        ImmutableSet.of(
            Reference.classFromClass(RuntimeAnnotation.class),
            Reference.classFromClass(DirectRefClassAnnotation.class),
            Reference.classFromClass(ImplementedClassAnnotation.class)),
        consumer.tracedTypes);
    assertTrue(consumer.tracedFields.isEmpty());
    assertTrue(consumer.tracedMethods.isEmpty());

    StringBuilder keepRulesBuilder = new StringBuilder();
    runTrace(
        sourceFile,
        TraceReferencesKeepRules.builder()
            .setOutputConsumer((string, handler) -> keepRulesBuilder.append(string))
            .build());
    String expected =
        StringUtils.lines(
            "-keep @interface " + DirectRefClassAnnotation.class.getTypeName() + " {",
            "}",
            "-keep @interface " + ImplementedClassAnnotation.class.getTypeName() + " {",
            "}",
            "-keep @interface " + RuntimeAnnotation.class.getTypeName() + " {",
            "}");
    assertEquals(expected, keepRulesBuilder.toString());
  }

  private Path compileIntermediateDex() throws Exception {
    // D8 --intermediate retains CLASS-retention annotations in the DEX output, allowing this test
    // to verify that TraceReferences ignores them for DEX inputs as well as classfiles.
    return testForD8(Backend.DEX)
        .addProgramClasses(Source.class)
        .setIntermediate(true)
        .compile()
        .inspect(inspector -> assertEquals(2, inspector.clazz(Source.class).annotations().size()))
        .writeToZip();
  }

  private void assertAllTargetClassesTraced(Path sourceFile) throws Exception {
    Consumer consumer = new Consumer();
    runTrace(sourceFile, consumer);
    assertEquals(
        TARGET_CLASSES.stream()
            .map(Reference::classFromClass)
            .collect(ImmutableSet.toImmutableSet()),
        consumer.tracedTypes);
  }

  @Test
  public void testClassFileInput() throws Exception {
    assertOnlyRuntimeAndCodeReferencesTraced(ToolHelper.getClassFileForTestClass(Source.class));
  }

  @Test
  public void testIntermediateDexInput() throws Exception {
    assertOnlyRuntimeAndCodeReferencesTraced(compileIntermediateDex());
  }

  @Test
  public void testRetainCompileTimeAnnotationsProperty() throws Exception {
    Path intermediateDex = compileIntermediateDex();
    assertNull(System.getProperty(RETAIN_PROPERTY));
    try {
      System.setProperty(RETAIN_PROPERTY, "true");
      assertAllTargetClassesTraced(ToolHelper.getClassFileForTestClass(Source.class));
      assertAllTargetClassesTraced(intermediateDex);
    } finally {
      System.clearProperty(RETAIN_PROPERTY);
    }
  }

  public enum EnumArg {
    ONE
  }

  public static class ClassArg {}

  @Retention(RetentionPolicy.CLASS)
  @Target(ElementType.TYPE)
  public @interface ClassRetentionClassAnnotation {
    EnumArg enumValue();

    Class<?> classValue();
  }

  @Retention(RetentionPolicy.CLASS)
  @Target(ElementType.FIELD)
  public @interface ClassRetentionFieldAnnotation {}

  @Retention(RetentionPolicy.CLASS)
  @Target(ElementType.CONSTRUCTOR)
  public @interface ClassRetentionConstructorAnnotation {}

  @Retention(RetentionPolicy.CLASS)
  @Target(ElementType.METHOD)
  public @interface ClassRetentionMethodAnnotation {}

  @Retention(RetentionPolicy.CLASS)
  @Target(ElementType.PARAMETER)
  public @interface ClassRetentionParameterAnnotation {}

  @Retention(RetentionPolicy.RUNTIME)
  @Target(ElementType.TYPE)
  public @interface RuntimeAnnotation {}

  @Retention(RetentionPolicy.CLASS)
  public @interface DirectRefClassAnnotation {}

  @Retention(RetentionPolicy.CLASS)
  public @interface ImplementedClassAnnotation {}

  @ClassRetentionClassAnnotation(enumValue = EnumArg.ONE, classValue = ClassArg.class)
  @RuntimeAnnotation
  abstract static class Source implements ImplementedClassAnnotation {
    @ClassRetentionFieldAnnotation public static int field;

    @ClassRetentionConstructorAnnotation
    public Source() {}

    @ClassRetentionMethodAnnotation
    public static Class<?> source(@ClassRetentionParameterAnnotation int param) {
      return DirectRefClassAnnotation.class;
    }
  }
}
