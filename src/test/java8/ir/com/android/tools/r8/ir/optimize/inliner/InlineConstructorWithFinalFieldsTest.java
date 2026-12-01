// Copyright (c) 2024, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.optimize.inliner;

import static com.android.tools.r8.utils.codeinspector.CodeMatchers.accessesField;
import static com.android.tools.r8.utils.codeinspector.CodeMatchers.invokesMethod;
import static com.android.tools.r8.utils.codeinspector.CodeMatchers.invokesMethodWithName;
import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsentIf;
import static com.android.tools.r8.utils.codeinspector.Matchers.isFinal;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresentAndRenamed;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import com.android.tools.r8.AlwaysInline;
import com.android.tools.r8.R8TestCompileResultBase;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.references.ClassReference;
import com.android.tools.r8.references.Reference;
import com.android.tools.r8.synthesis.SyntheticItemsTestUtils;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.InternalOptions.InlinerOptions;
import com.android.tools.r8.utils.MethodReferenceUtils;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.FieldSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.android.tools.r8.utils.internal.BooleanUtils;
import com.google.common.collect.Sets;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

@RunWith(Parameterized.class)
public class InlineConstructorWithFinalFieldsTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameter(1)
  public boolean skipStoreStoreFenceInConstructorInlining;

  @Parameters(name = "{0}, skip: {1}")
  public static List<Object[]> data() {
    return buildParameters(
        getTestParameters()
            .withAllRuntimesAndApiLevels()
            .withApiLevel(AndroidApiLevel.N)
            .withoutCollapsedDexRuntimes()
            .build(),
        BooleanUtils.values());
  }

  @Test
  public void test() throws Exception {
    testForR8(parameters)
        .addProgramClasses(Main.class)
        // Use most recent android.jar so that VarHandle is present.
        .applyIf(
            parameters.isDexRuntime(),
            testBuilder -> testBuilder.addLibraryFiles(ToolHelper.getMostRecentAndroidJar()))
        .addKeepMainRule(Main.class)
        .addOptionsModification(
            options -> {
              InlinerOptions inlinerOptions = options.inlinerOptions();
              assertFalse(inlinerOptions.enableConstructorInliningWithFinalFieldsPreAndroidT);
              inlinerOptions.enableConstructorInliningWithFinalFieldsPreAndroidT = true;
              inlinerOptions.skipStoreStoreFenceInConstructorInlining =
                  skipStoreStoreFenceInConstructorInlining;
            })
        .enableAlwaysInliningAnnotations()
        .collectSyntheticItems()
        .compile()
        .inspectWithSyntheticItems(
            (inspector, syntheticItems) -> {
              ClassSubject mainClassSubject = inspector.clazz(Main.class);
              assertThat(mainClassSubject, isPresent());

              FieldSubject xFieldSubject = mainClassSubject.uniqueFieldWithOriginalName("x");
              assertThat(xFieldSubject, isPresent());

              FieldSubject yFieldSubject = mainClassSubject.uniqueFieldWithOriginalName("y");
              assertThat(yFieldSubject, isPresent());

              MethodSubject initMethodSubject = mainClassSubject.init("int", "int");
              assertThat(
                  initMethodSubject,
                  isAbsentIf(
                      parameters.canUseJavaLangInvokeVarHandleStoreStoreFence()
                          || parameters.canUseUnsafeStoreFence()
                          || (parameters.canInitNewInstanceUsingSuperclassConstructor()
                              && skipStoreStoreFenceInConstructorInlining)));

              MethodSubject mainMethodSubject = mainClassSubject.mainMethod();
              assertThat(mainMethodSubject, isPresent());

              if (initMethodSubject.isPresent()) {
                assertThat(mainMethodSubject, invokesMethod(initMethodSubject));
                assertThat(xFieldSubject, isFinal());
                assertThat(yFieldSubject, isFinal());
              } else {
                assertThat(
                    mainMethodSubject,
                    invokesMethod(MethodReferenceUtils.instanceConstructor(Object.class)));
                if (skipStoreStoreFenceInConstructorInlining) {
                  assertThat(mainMethodSubject, not(invokesMethodWithName("storeStoreFence")));
                  // Synthetic Unsafe class not present.
                  assertEquals(1, inspector.allClasses().size());
                } else if (parameters.canUseJavaLangInvokeVarHandleStoreStoreFence()) {
                  // Synthetic Unsafe class not present.
                  assertEquals(1, inspector.allClasses().size());
                  assertThat(
                      mainMethodSubject,
                      invokesMethod(
                          Reference.methodFromDescriptor(
                              "Ljava/lang/invoke/VarHandle;", "storeStoreFence", "()V")));
                } else {
                  ClassSubject unsafeClass =
                      inspector.clazz(SyntheticItemsTestUtils.syntheticUnsafeClass(Main.class));
                  assertThat(unsafeClass, isPresentAndRenamed());

                  // Synthetic Unsafe class should have exactly one "unsafe" field.
                  assertEquals(
                      Sets.newHashSet("unsafe"),
                      unsafeClass.allFields().stream()
                          .map(FieldSubject::getOriginalFieldName)
                          .collect(Collectors.toSet()));

                  // Synthetic Unsafe class should only have a <clinit>.
                  assertEquals(
                      Sets.newHashSet("<clinit>"),
                      unsafeClass.allMethods().stream()
                          .map(MethodSubject::getOriginalMethodName)
                          .collect(Collectors.toSet()));

                  ClassSubject storeStoreFenceClass =
                      inspector.clazz(
                          SyntheticItemsTestUtils.syntheticStoreStoreFenceClass(Main.class));
                  assertThat(storeStoreFenceClass, isPresentAndRenamed());
                  assertEquals(0, storeStoreFenceClass.allFields().size());
                  assertThat(storeStoreFenceClass.clinit(), isAbsent());
                  assertEquals(1, storeStoreFenceClass.allMethods().size());

                  MethodSubject storeStoreFenceMethod =
                      storeStoreFenceClass.uniqueMethodWithOriginalName("storeStoreFence");
                  assertThat(storeStoreFenceMethod, isPresentAndRenamed());

                  ClassSubject apiOutlineClass =
                      inspector.clazz(syntheticItems.syntheticApiOutlineClass(Main.class, 0));
                  assertThat(apiOutlineClass, isPresentAndRenamed());
                  MethodSubject apiOutlineMethod = apiOutlineClass.uniqueMethod();
                  assertThat(
                      apiOutlineMethod,
                      invokesMethod(
                          Reference.methodFromDescriptor(
                              "Ljava/lang/invoke/VarHandle;", "storeStoreFence", "()V")));

                  assertThat(
                      storeStoreFenceMethod,
                      accessesField(
                          Reference.field(
                              Reference.classFromDescriptor("Landroid/os/Build$VERSION;"),
                              "SDK_INT",
                              Reference.INT)));
                  assertThat(storeStoreFenceMethod, invokesMethod(apiOutlineMethod));
                  assertThat(
                      storeStoreFenceMethod,
                      not(
                          invokesMethod(
                              Reference.methodFromDescriptor(
                                  "Ljava/lang/invoke/VarHandle;", "storeStoreFence", "()V"))));
                  assertThat(
                      storeStoreFenceMethod,
                      accessesField(unsafeClass.uniqueFieldWithOriginalName("unsafe")));
                  assertThat(
                      storeStoreFenceMethod,
                      invokesMethod(
                          Reference.methodFromDescriptor(
                              "Lsun/misc/Unsafe;", "storeFence", "()V")));
                  assertThat(mainMethodSubject, invokesMethod(storeStoreFenceMethod));
                }
                assertThat(xFieldSubject, not(isFinal()));
                assertThat(yFieldSubject, not(isFinal()));
              }
            })
        .applyIf(
            parameters.isDexRuntime(),
            result -> result.addRunClasspathClassFileData(getBuildVersionClassFileData()))
        .run(parameters.getRuntime(), Main.class, "20", "22")
        .assertSuccessWithOutputLines("42");
  }

  @Test
  public void testFeatureSplit() throws Exception {
    parameters.assumeDexRuntime();
    assumeFalse(skipStoreStoreFenceInConstructorInlining);
    assumeTrue(
        parameters.canUseUnsafeStoreFence()
            && !parameters.canUseJavaLangInvokeVarHandleStoreStoreFence());
    R8TestCompileResultBase<?> compileResult =
        testForR8(parameters)
            .addProgramClasses(Main.class)
            .addFeatureSplit(AFeatureClass.class)
            // Use most recent android.jar so that VarHandle is present.
            .addLibraryFiles(ToolHelper.getMostRecentAndroidJar())
            .addKeepMainRule(Main.class)
            .addKeepClassRules(AFeatureClass.class)
            .addOptionsModification(
                options -> {
                  InlinerOptions inlinerOptions = options.inlinerOptions();
                  assertFalse(inlinerOptions.enableConstructorInliningWithFinalFieldsPreAndroidT);
                  inlinerOptions.enableConstructorInliningWithFinalFieldsPreAndroidT = true;
                })
            .enableAlwaysInliningAnnotations()
            .collectSyntheticItems()
            .compile();
    SyntheticItemsTestUtils syntheticItems = compileResult.getSyntheticItems();
    compileResult
        .inspect(
            baseInspector -> {
              assertThat(
                  baseInspector.clazz(
                      SyntheticItemsTestUtils.syntheticUnsafeClass(AFeatureClass.class)),
                  isPresentAndRenamed());
              assertThat(
                  baseInspector.clazz(
                      SyntheticItemsTestUtils.syntheticStoreStoreFenceClass(AFeatureClass.class)),
                  isPresentAndRenamed());
              assertThat(
                  baseInspector.clazz(
                      syntheticItems.syntheticApiOutlineClass(AFeatureClass.class, 0)),
                  isPresentAndRenamed());
            },
            featureInspector -> {
              assertEquals(1, featureInspector.allClasses().size());
              assertThat(featureInspector.clazz(AFeatureClass.class), isPresent());
            })
        .addRunClasspathClassFileData(getBuildVersionClassFileData())
        .run(parameters.getRuntime(), Main.class, "20", "22")
        .assertSuccessWithOutputLines("42");
  }

  @Test
  public void testAndroidxApi34ImplContext() throws Exception {
    parameters.assumeDexRuntime();
    assumeFalse(skipStoreStoreFenceInConstructorInlining);
    assumeTrue(
        parameters.canUseUnsafeStoreFence()
            && !parameters.canUseJavaLangInvokeVarHandleStoreStoreFence());
    ClassReference androidxApi34Impl =
        Reference.classFromDescriptor("Landroidx/activity/Api34Impl;");
    testForR8(parameters)
        .addProgramClasses(Main.class)
        .addProgramClassFileData(
            transformer(AndroidxApi34Impl.class)
                .setClassDescriptor(androidxApi34Impl.getDescriptor())
                .transform())
        // Use most recent android.jar so that VarHandle is present.
        .addLibraryFiles(ToolHelper.getMostRecentAndroidJar())
        .addKeepMainRule(Main.class)
        .addKeepClassRules(androidxApi34Impl.getTypeName())
        .addOptionsModification(
            options -> {
              InlinerOptions inlinerOptions = options.inlinerOptions();
              assertFalse(inlinerOptions.enableConstructorInliningWithFinalFieldsPreAndroidT);
              inlinerOptions.enableConstructorInliningWithFinalFieldsPreAndroidT = true;
            })
        .enableAlwaysInliningAnnotations()
        .collectSyntheticItems()
        .compile()
        .inspectWithSyntheticItems(
            (inspector, syntheticItems) -> {
              ClassSubject mainClassSubject = inspector.clazz(Main.class);
              assertThat(mainClassSubject, isPresent());

              ClassSubject unsafeClass =
                  inspector.clazz(SyntheticItemsTestUtils.syntheticUnsafeClass(androidxApi34Impl));
              assertThat(unsafeClass, isPresentAndRenamed());

              ClassSubject storeStoreFenceClass =
                  inspector.clazz(
                      SyntheticItemsTestUtils.syntheticStoreStoreFenceClass(androidxApi34Impl));
              assertThat(storeStoreFenceClass, isPresentAndRenamed());
              MethodSubject storeStoreFenceMethod =
                  storeStoreFenceClass.uniqueMethodWithOriginalName("storeStoreFence");
              assertThat(storeStoreFenceMethod, isPresentAndRenamed());

              ClassSubject apiOutlineClass =
                  inspector.clazz(syntheticItems.syntheticApiOutlineClass(androidxApi34Impl, 0));
              assertThat(apiOutlineClass, isPresentAndRenamed());
              MethodSubject apiOutlineMethod = apiOutlineClass.uniqueMethod();
              assertThat(
                  apiOutlineMethod,
                  invokesMethod(
                      Reference.methodFromDescriptor(
                          "Ljava/lang/invoke/VarHandle;", "storeStoreFence", "()V")));

              assertThat(
                  storeStoreFenceMethod,
                  accessesField(
                      Reference.field(
                          Reference.classFromDescriptor("Landroid/os/Build$VERSION;"),
                          "SDK_INT",
                          Reference.INT)));
              assertThat(storeStoreFenceMethod, invokesMethod(apiOutlineMethod));
              assertThat(
                  storeStoreFenceMethod,
                  not(
                      invokesMethod(
                          Reference.methodFromDescriptor(
                              "Ljava/lang/invoke/VarHandle;", "storeStoreFence", "()V"))));
              assertThat(
                  storeStoreFenceMethod,
                  accessesField(unsafeClass.uniqueFieldWithOriginalName("unsafe")));
              assertThat(
                  storeStoreFenceMethod,
                  invokesMethod(
                      Reference.methodFromDescriptor("Lsun/misc/Unsafe;", "storeFence", "()V")));
              assertThat(mainClassSubject.mainMethod(), invokesMethod(storeStoreFenceMethod));
            })
        .addRunClasspathClassFileData(getBuildVersionClassFileData())
        .run(parameters.getRuntime(), Main.class, "20", "22")
        .assertSuccessWithOutputLines("42");
  }

  private byte[] getBuildVersionClassFileData() {
    int sdkInt = parameters.getRuntime().asDex().getMinApiLevel().getMajor();
    ClassWriter cw = new ClassWriter(0);
    cw.visit(
        Opcodes.V1_8,
        Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
        "android/os/Build$VERSION",
        null,
        "java/lang/Object",
        null);
    cw.visitField(
            Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
            "SDK_INT",
            "I",
            null,
            sdkInt)
        .visitEnd();
    cw.visitEnd();
    return cw.toByteArray();
  }

  static class Main {

    final int x;
    final int y;

    @AlwaysInline
    Main(int x, int y) {
      this.x = x;
      this.y = y;
    }

    public static void main(String[] args) {
      Main main = new Main(Integer.parseInt(args[0]), Integer.parseInt(args[1]));
      System.out.println(main);
    }

    @Override
    public String toString() {
      return Integer.toString(x + y);
    }
  }

  public static class AFeatureClass {}

  public static class AndroidxApi34Impl {}
}
