// Copyright (c) 2022, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.compilerapi.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.DexIndexedConsumer;
import com.android.tools.r8.Diagnostic;
import com.android.tools.r8.DiagnosticsHandler;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.compilerapi.CompilerApiTest;
import com.android.tools.r8.compilerapi.CompilerApiTestRunner;
import com.android.tools.r8.errors.UnsupportedConstDynamicDiagnostic;
import com.android.tools.r8.errors.UnsupportedConstMethodHandleDiagnostic;
import com.android.tools.r8.errors.UnsupportedConstMethodTypeDiagnostic;
import com.android.tools.r8.errors.UnsupportedDefaultInterfaceMethodDiagnostic;
import com.android.tools.r8.errors.UnsupportedFeatureDiagnostic;
import com.android.tools.r8.errors.UnsupportedInvokeCustomDiagnostic;
import com.android.tools.r8.errors.UnsupportedInvokePolymorphicMethodHandleDiagnostic;
import com.android.tools.r8.errors.UnsupportedInvokePolymorphicVarHandleDiagnostic;
import com.android.tools.r8.errors.UnsupportedPrivateInterfaceMethodDiagnostic;
import com.android.tools.r8.errors.UnsupportedStaticInterfaceMethodDiagnostic;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.position.Position;
import com.android.tools.r8.utils.internal.BooleanBox;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import org.junit.Test;

public class UnsupportedFeaturesDiagnosticApiTest extends CompilerApiTestRunner {

  public UnsupportedFeaturesDiagnosticApiTest(TestParameters parameters) {
    super(parameters);
  }

  @Override
  public Class<? extends CompilerApiTest> binaryTestClass() {
    return ApiTest.class;
  }

  @Test
  public void test() {
    check(UnsupportedDefaultInterfaceMethodDiagnostic::new, "default-interface-method", 24);
    check(UnsupportedStaticInterfaceMethodDiagnostic::new, "static-interface-method", 24);
    check(UnsupportedPrivateInterfaceMethodDiagnostic::new, "private-interface-method", 24);
    check(UnsupportedInvokeCustomDiagnostic::new, "invoke-custom", 26);
    check(
        UnsupportedInvokePolymorphicMethodHandleDiagnostic::new,
        "invoke-polymorphic-method-handle",
        26);
    check(
        UnsupportedInvokePolymorphicVarHandleDiagnostic::new, "invoke-polymorphic-var-handle", 28);
    check(UnsupportedConstMethodHandleDiagnostic::new, "const-method-handle", 28);
    check(UnsupportedConstMethodTypeDiagnostic::new, "const-method-type", 28);
    check(UnsupportedConstDynamicDiagnostic::new, "const-dynamic", -1);
  }

  private void check(
      BiFunction<Origin, Position, UnsupportedFeatureDiagnostic> makeFn,
      String descriptor,
      int level) {
    int expectedMinor = level == -1 ? -1 : 0;
    BooleanBox called = new BooleanBox();
    ApiTest test = new ApiTest(ApiTest.PARAMETERS);
    test.run(
        makeFn.apply(Origin.unknown(), Position.UNKNOWN),
        result -> {
          called.set();
          assertEquals(
              descriptor + " @ " + level + " (" + level + ", " + expectedMinor + ")", result);
        });
    assertTrue(called.get());
  }

  public static class ApiTest extends CompilerApiTest {

    public ApiTest(Object parameters) {
      super(parameters);
    }

    public void run(Diagnostic diagnostic, Consumer<String> consumer) {
      DiagnosticsHandler myHandler =
          new DiagnosticsHandler() {
            @Override
            public void warning(Diagnostic warning) {
              // Use bitwise | so test() links every diagnostic type after
              // UnsupportedFeatureDiagnostic.
              if (warning instanceof UnsupportedConstDynamicDiagnostic
                  | warning instanceof UnsupportedConstMethodHandleDiagnostic
                  | warning instanceof UnsupportedConstMethodTypeDiagnostic
                  | warning instanceof UnsupportedDefaultInterfaceMethodDiagnostic
                  | warning instanceof UnsupportedFeatureDiagnostic
                  | warning instanceof UnsupportedInvokeCustomDiagnostic
                  | warning instanceof UnsupportedInvokePolymorphicMethodHandleDiagnostic
                  | warning instanceof UnsupportedInvokePolymorphicVarHandleDiagnostic
                  | warning instanceof UnsupportedPrivateInterfaceMethodDiagnostic
                  | warning instanceof UnsupportedStaticInterfaceMethodDiagnostic) {
                UnsupportedFeatureDiagnostic unsupportedFeature =
                    (UnsupportedFeatureDiagnostic) warning;
                String featureDescriptor = unsupportedFeature.getFeatureDescriptor();
                int supportedApiLevel = unsupportedFeature.getSupportedApiLevel();
                int supportedApiLevelMajor = unsupportedFeature.getSupportedApiLevelMajor();
                int supportedApiLevelMinor = unsupportedFeature.getSupportedApiLevelMinor();
                consumer.accept(
                    featureDescriptor
                        + " @ "
                        + supportedApiLevel
                        + " ("
                        + supportedApiLevelMajor
                        + ", "
                        + supportedApiLevelMinor
                        + ")");
              }
            }
          };
      myHandler.warning(diagnostic);
    }

    @Test
    public void test() throws Exception {
      List<String> diagnostics = new ArrayList<>();
      D8.run(
          D8Command.builder(
                  new DiagnosticsHandler() {
                    @Override
                    public void warning(Diagnostic warning) {
                      run(warning, diagnostics::add);
                    }
                  })
              .addClassProgramData(getBytesForClass(getMockClassWithLambda()), Origin.unknown())
              .addLibraryFiles(getAndroidJar())
              .setMinApiLevel(1)
              .setDisableDesugaring(true)
              .setProgramConsumer(DexIndexedConsumer.emptyConsumer())
              .build());
      assertEquals(Collections.singletonList("invoke-custom @ 26 (26, 0)"), diagnostics);
    }
  }
}
