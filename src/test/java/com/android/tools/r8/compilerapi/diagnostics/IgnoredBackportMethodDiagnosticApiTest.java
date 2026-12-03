// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.compilerapi.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.DexIndexedConsumer;
import com.android.tools.r8.Diagnostic;
import com.android.tools.r8.DiagnosticsHandler;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.compilerapi.CompilerApiTest;
import com.android.tools.r8.compilerapi.CompilerApiTestRunner;
import com.android.tools.r8.errors.IgnoredBackportMethodDiagnostic;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.references.FieldReference;
import com.android.tools.r8.references.MethodReference;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.Test;

public class IgnoredBackportMethodDiagnosticApiTest extends CompilerApiTestRunner {

  public IgnoredBackportMethodDiagnosticApiTest(TestParameters parameters) {
    super(parameters);
  }

  @Override
  public Class<? extends CompilerApiTest> binaryTestClass() {
    return ApiTest.class;
  }

  @Test
  public void test() throws Exception {
    new ApiTest(ApiTest.PARAMETERS).test();
  }

  public static class ApiTest extends CompilerApiTest {

    public ApiTest(Object parameters) {
      super(parameters);
    }

    public void run(Consumer<String> consumer) throws Exception {
      D8.run(
          D8Command.builder(
                  new DiagnosticsHandler() {
                    @Override
                    public void warning(Diagnostic warning) {
                      if (warning instanceof IgnoredBackportMethodDiagnostic) {
                        IgnoredBackportMethodDiagnostic diagnostic =
                            (IgnoredBackportMethodDiagnostic) warning;
                        MethodReference method = diagnostic.getIgnoredBackportMethod();
                        FieldReference field = diagnostic.getIgnoredBackportField();
                        assertNotNull(method);
                        assertNull(field);
                        int configuredMinApi = diagnostic.getConfiguredMinApiLevel();
                        int configuredMinApiMajor = diagnostic.getConfiguredMinApiLevelMajor();
                        int configuredMinApiMinor = diagnostic.getConfiguredMinApiLevelMinor();
                        consumer.accept(
                            method.getHolderClass().getTypeName()
                                + "#"
                                + method.getMethodName()
                                + " @ "
                                + configuredMinApi
                                + " ("
                                + configuredMinApiMajor
                                + ", "
                                + configuredMinApiMinor
                                + ")");
                      }
                    }
                  })
              .addClassProgramData(getBytesForClass(getMockClassWithBackport()), Origin.unknown())
              .addLibraryFiles(getAndroidJar())
              .setAndroidPlatformBuild(true)
              .setMinApiLevel(16, 0)
              .setProgramConsumer(DexIndexedConsumer.emptyConsumer())
              .build());
    }

    @Test
    public void test() throws Exception {
      Set<String> diagnostics = new HashSet<>();
      run(diagnostics::add);
      assertEquals(Collections.singleton("java.lang.Boolean#compare @ 16 (16, 0)"), diagnostics);
    }
  }
}
