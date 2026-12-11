// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.analysis.sideeffect;

import static com.android.tools.r8.utils.codeinspector.CodeMatchers.instantiatesClass;
import static com.android.tools.r8.utils.codeinspector.CodeMatchers.invokesMethod;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;

import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper.DexVm.Version;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.google.common.collect.ImmutableList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class DeadLibraryConstructorWithRuntimeFinalizerTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters()
        .withDexRuntimesStartingFromIncluding(Version.V5_1_1)
        .withAllApiLevels()
        .build();
  }

  @Test
  public void testD8() throws Exception {
    testForD8(parameters)
        .addProgramClassFileData(getTransformedMainClass())
        .addLibraryFiles(parameters.getDefaultAndroidJarAbove(AndroidApiLevel.P))
        .release()
        .compile()
        .inspect(
            inspector -> {
              ClassSubject mainClass = inspector.clazz(Main.class);
              assertThat(mainClass, isPresent());
              MethodSubject createUnusedPath =
                  mainClass.uniqueMethodWithOriginalName("createUnusedPath");
              assertThat(createUnusedPath, isPresent());
              assertThat(createUnusedPath, instantiatesClass("android.graphics.Path"));
              assertThat(
                  createUnusedPath,
                  invokesMethod("void", "android.graphics.Path", "<init>", ImmutableList.of()));
            })
        .addRunClasspathClassFileData(getTransformedRuntimePathClass())
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("initialized");
  }

  @Test
  public void testR8() throws Exception {
    testForR8(parameters)
        .addProgramClassFileData(getTransformedMainClass())
        .addKeepMainRule(Main.class)
        .addKeepMethodRules(Main.class, "public static void onFinalize(long)")
        .addLibraryFiles(parameters.getDefaultAndroidJarAbove(AndroidApiLevel.P))
        .enableInliningAnnotations()
        .compile()
        .inspect(
            inspector -> {
              ClassSubject mainClass = inspector.clazz(Main.class);
              assertThat(mainClass, isPresent());
              MethodSubject createUnusedPath =
                  mainClass.uniqueMethodWithOriginalName("createUnusedPath");
              assertThat(createUnusedPath, isPresent());
              assertThat(createUnusedPath, instantiatesClass("android.graphics.Path"));
              // TODO(b/594322052): R8 removes the <init>() call while keeping new-instance.
              assertThat(
                  createUnusedPath,
                  not(
                      invokesMethod(
                          "void", "android.graphics.Path", "<init>", ImmutableList.of())));
            })
        .addRunClasspathClassFileData(getTransformedRuntimePathClass())
        .run(parameters.getRuntime(), Main.class)
        // TODO(b/594322052): Calling finalize() on the uninitialized Path observes
        //  mNativePath == 0.
        .assertSuccessWithOutputLines("null native path");
  }

  private static byte[] getTransformedMainClass() {
    return transformer(Main.class)
        .replaceClassDescriptorInMethodInstructions(
            descriptor(Path.class), "Landroid/graphics/Path;")
        .transform();
  }

  private static byte[] getTransformedRuntimePathClass() {
    return transformer(Path.class).setClassDescriptor("Landroid/graphics/Path;").transform();
  }

  public static class Main {

    static final CountDownLatch fence = new CountDownLatch(1);

    public static void main(String[] args) throws Exception {
      createUnusedPath();
      Runtime.getRuntime().gc();
      Runtime.getRuntime().runFinalization();
      if (!fence.await(30, TimeUnit.SECONDS)) {
        System.out.println("timeout");
      }
    }

    @NeverInline
    private static void createUnusedPath() {
      new Path();
    }

    public static void onFinalize(long nativePath) {
      System.out.println(nativePath == 0 ? "null native path" : "initialized");
      fence.countDown();
    }
  }

  public static class /*android.graphics.*/ Path {

    private long mNativePath;

    public Path() {
      mNativePath = 1;
    }

    @Override
    protected void finalize() throws Throwable {
      try {
        Main.onFinalize(mNativePath);
      } finally {
        super.finalize();
      }
    }
  }
}
