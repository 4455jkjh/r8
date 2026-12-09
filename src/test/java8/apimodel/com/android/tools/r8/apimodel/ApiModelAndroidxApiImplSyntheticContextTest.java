// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.apimodel;

import static com.android.tools.r8.apimodel.ApiModelingTestHelper.setMockApiLevelForClass;
import static com.android.tools.r8.utils.codeinspector.CodeMatchers.invokesMethod;
import static com.android.tools.r8.utils.codeinspector.CodeMatchers.invokesMethodWithHolderAndName;
import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;

import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestCompilerBuilder;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.partial.R8PartialCompilationConfiguration;
import com.android.tools.r8.references.ClassReference;
import com.android.tools.r8.references.MethodReference;
import com.android.tools.r8.references.Reference;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.google.common.collect.ImmutableList;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class ApiModelAndroidxApiImplSyntheticContextTest extends TestBase {

  private static final ClassReference API_30_CLASS =
      Reference.classFromDescriptor("Landroidx/a/TestApi30Impl;");
  private static final ClassReference API_24_CLASS =
      Reference.classFromDescriptor("Landroidx/b/TestApi24Impl;");

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public ApiModelAndroidxApiImplSyntheticContextTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  // Full R8 Outliner with mixed contexts (TestApi30Impl + OutlinerMain): Outliner picks
  // TestApi30Impl as the representative, so LIR API outlining treats the shared outline as a manual
  // API 30 outline and skips outlining the API 26 calls.
  @Test
  public void testR8Outliner() throws Exception {
    testForR8(Backend.DEX)
        .addProgramClassFileData(
            apiImpl(API_30_CLASS), mainCalling(OutlinerMain.class, API_30_CLASS))
        .apply(this::configureApi26Library)
        .addKeepMainRule(OutlinerMain.class)
        .enableInliningAnnotations()
        .addOptionsModification(options -> options.outline.threshold = 2)
        .collectSyntheticItems()
        .compile()
        .inspectWithSyntheticItems(
            (inspector, syntheticItems) -> {
              ClassSubject outlineClass =
                  inspector.syntheticClass(syntheticItems.syntheticOutlineClass(API_30_CLASS, 0));
              assertThat(outlineClass, isPresent());
              MethodSubject outlineMethod = outlineClass.uniqueMethod();

              MethodSubject mainCallThree =
                  inspector.clazz(OutlinerMain.class).uniqueMethodWithOriginalName("callThree");
              assertThat(mainCallThree, invokesMethod(outlineMethod));

              // TODO(b/592098074): LibraryClass26 calls should be outlined from the shared outline.
              assertThat(
                  outlineMethod, invokesMethodWithHolderAndName(LibraryClass26.class, "foo"));
              assertThat(
                  outlineMethod, invokesMethodWithHolderAndName(LibraryClass26.class, "bar"));
              assertThat(
                  outlineMethod, invokesMethodWithHolderAndName(LibraryClass26.class, "baz"));
              assertThat(
                  inspector.syntheticClass(
                      syntheticItems.syntheticApiOutlineClass(API_30_CLASS, 0)),
                  isAbsent());
            });
  }

  // Full R8 Outliner where all candidate contexts are ApiXXImpl classes (TestApi30Impl +
  // TestApi24Impl): TestApi30Impl sorts first, leaving API 26 calls un-outlined for TestApi24Impl.
  @Test
  public void testR8OutlinerOnlyApiImplContexts() throws Exception {
    testForR8(Backend.DEX)
        .addProgramClassFileData(apiImpl(API_30_CLASS), apiImpl(API_24_CLASS))
        .apply(this::configureApi26Library)
        .addKeepRules(
            "-keep class " + API_30_CLASS.getTypeName() + " { public static void callThree(); }",
            "-keep class " + API_24_CLASS.getTypeName() + " { public static void callThree(); }")
        .enableInliningAnnotations()
        .addOptionsModification(options -> options.outline.threshold = 2)
        .collectSyntheticItems()
        .compile()
        .inspectWithSyntheticItems(
            (inspector, syntheticItems) -> {
              ClassSubject outlineClass =
                  inspector.syntheticClass(syntheticItems.syntheticOutlineClass(API_30_CLASS, 0));
              assertThat(outlineClass, isPresent());
              MethodSubject outlineMethod = outlineClass.uniqueMethod();

              MethodSubject api24CallThree =
                  inspector.clazz(API_24_CLASS).uniqueMethodWithOriginalName("callThree");
              assertThat(api24CallThree, invokesMethod(outlineMethod));

              // TODO(b/592098074): LibraryClass26 calls should be outlined from the shared outline.
              assertThat(
                  outlineMethod, invokesMethodWithHolderAndName(LibraryClass26.class, "foo"));
              assertThat(
                  outlineMethod, invokesMethodWithHolderAndName(LibraryClass26.class, "bar"));
              assertThat(
                  outlineMethod, invokesMethodWithHolderAndName(LibraryClass26.class, "baz"));
              assertThat(
                  inspector.syntheticClass(
                      syntheticItems.syntheticApiOutlineClass(API_30_CLASS, 0)),
                  isAbsent());
            });
  }

  // R8 partial shared lambda (TestApi30Impl + LambdaMain): D8 merges both lambdas under
  // TestApi30Impl before LIR API outlining runs in R8, leaving LibraryClass26.foo() un-outlined.
  @Test
  public void testR8PartialSharedLambda() throws Exception {
    testForR8Partial(Backend.DEX)
        .addProgramClassFileData(apiImpl(API_30_CLASS), mainCalling(LambdaMain.class, API_30_CLASS))
        .setR8PartialConfiguration(R8PartialCompilationConfiguration.Builder::excludeAll)
        .apply(this::configureApi26Library)
        .collectSyntheticItems()
        .compile()
        .inspectWithSyntheticItems(
            (inspector, syntheticItems) -> {
              ClassReference sharedLambda = syntheticItems.syntheticLambdaClass(API_30_CLASS, 0);
              assertEquals(sharedLambda, syntheticItems.syntheticLambdaClass(LambdaMain.class, 0));
              ClassSubject lambdaClass = inspector.syntheticClass(sharedLambda);
              assertThat(lambdaClass, isPresent());
              MethodSubject runMethod = lambdaClass.uniqueMethodWithOriginalName("run");

              // TODO(b/592098074): LibraryClass26.foo() should be outlined from the shared lambda.
              assertThat(runMethod, invokesMethodWithHolderAndName(LibraryClass26.class, "foo"));
              assertThat(
                  inspector.syntheticClass(
                      syntheticItems.syntheticApiOutlineClass(API_30_CLASS, 0)),
                  isAbsent());
            });
  }

  private byte[] apiImpl(ClassReference target) throws IOException {
    return transformer(ApiCaller.class).setClassDescriptor(target.getDescriptor()).transform();
  }

  private byte[] mainCalling(Class<?> mainClass, ClassReference apiImplClass) throws IOException {
    return transformer(mainClass)
        .replaceClassDescriptorInMethodInstructions(
            descriptor(ApiCaller.class), apiImplClass.getDescriptor())
        .transform();
  }

  private void configureApi26Library(TestCompilerBuilder<?, ?, ?, ?, ?> builder)
      throws NoSuchMethodException {
    List<MethodReference> api26Methods =
        ImmutableList.of(
            Reference.methodFromMethod(LibraryClass26.class.getDeclaredMethod("foo")),
            Reference.methodFromMethod(LibraryClass26.class.getDeclaredMethod("bar")),
            Reference.methodFromMethod(LibraryClass26.class.getDeclaredMethod("baz")));
    Consumer<InternalOptions> optionsModifier =
        options -> {
          for (MethodReference method : api26Methods) {
            options.apiModelingOptions().methodApiMapping.put(method, AndroidApiLevel.O);
          }
        };
    builder
        .addLibraryClasses(LibraryClass26.class)
        .addLibraryFiles(ToolHelper.getMostRecentAndroidJar())
        .setMinApi(AndroidApiLevel.L)
        .apply(setMockApiLevelForClass(LibraryClass26.class, AndroidApiLevel.O));
    if (builder.isR8PartialTestBuilder()) {
      builder.asR8PartialTestBuilder().addGlobalOptionsModification(optionsModifier);
    } else {
      builder.addOptionsModification(optionsModifier);
    }
  }

  public static class LibraryClass26 {

    public static void foo() {
      System.out.println("foo");
    }

    public static void bar() {
      System.out.println("bar");
    }

    public static void baz() {
      System.out.println("baz");
    }
  }

  public static class /* androidx.a. */ ApiCaller {

    @NeverInline
    public static void callThree() {
      LibraryClass26.foo();
      LibraryClass26.bar();
      LibraryClass26.baz();
    }

    @NeverInline
    public static Runnable getRunnable() {
      return LibraryClass26::foo;
    }
  }

  public static class OutlinerMain {

    @NeverInline
    public static void callThree() {
      LibraryClass26.foo();
      LibraryClass26.bar();
      LibraryClass26.baz();
    }

    public static void main(String[] args) {
      if (args.length > 0) {
        ApiCaller.callThree();
        callThree();
      }
    }
  }

  public static class LambdaMain {

    @NeverInline
    public static void runIt(Runnable r) {
      System.out.println(r);
      r.run();
    }

    public static void main(String[] args) {
      runIt(args.length > 0 ? ApiCaller.getRunnable() : LibraryClass26::foo);
    }
  }
}
