// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.compilerapi.minapi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.BackportedMethodList;
import com.android.tools.r8.BackportedMethodListCommand;
import com.android.tools.r8.CompilationFailedException;
import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.DexIndexedConsumer;
import com.android.tools.r8.Diagnostic;
import com.android.tools.r8.DiagnosticsHandler;
import com.android.tools.r8.L8Command;
import com.android.tools.r8.R8;
import com.android.tools.r8.R8Command;
import com.android.tools.r8.StringConsumer;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.compilerapi.CompilerApiTest;
import com.android.tools.r8.compilerapi.CompilerApiTestRunner;
import com.android.tools.r8.errors.UnsupportedAndroidApiLevelDiagnostic;
import com.android.tools.r8.errors.UnsupportedMinApiMinorLevelDiagnostic;
import com.android.tools.r8.ir.desugar.desugaredlibrary.lint.DesugaredMethodsList;
import com.android.tools.r8.ir.desugar.desugaredlibrary.lint.DesugaredMethodsListCommand;
import com.android.tools.r8.metadata.D8BuildMetadata;
import com.android.tools.r8.metadata.D8OptionsMetadata;
import com.android.tools.r8.metadata.R8BuildMetadata;
import com.android.tools.r8.metadata.R8OptionsMetadata;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.utils.InternalOptions;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class MinApiMinorLevelApiTest extends CompilerApiTestRunner {

  public MinApiMinorLevelApiTest(TestParameters parameters) {
    super(parameters);
  }

  @Override
  public Class<? extends CompilerApiTest> binaryTestClass() {
    return ApiTest.class;
  }

  @Test
  public void testD8() throws Exception {
    ApiTest apiTest = new ApiTest(ApiTest.PARAMETERS);
    apiTest.testD8();
    D8BuildMetadata minorMetadata = apiTest.runD8(36, 1);
    ApiTest.verifyD8OptionsMetadata(minorMetadata.getOptionsMetadata(), 36, 1);
    String json = minorMetadata.toJson();
    assertTrue(json, json.contains("\"minApiLevelMajor\":36"));
    assertTrue(json, json.contains("\"minApiLevelMinor\":1"));
    D8BuildMetadata roundTripped = D8BuildMetadata.fromJson(json);
    assertNotNull(roundTripped);
    ApiTest.verifyD8OptionsMetadata(roundTripped.getOptionsMetadata(), 36, 1);
  }

  @Test
  public void testR8() throws Exception {
    ApiTest apiTest = new ApiTest(ApiTest.PARAMETERS);
    apiTest.testR8();
    R8BuildMetadata minorMetadata = apiTest.runR8(36, 1);
    ApiTest.verifyR8OptionsMetadata(minorMetadata.getOptionsMetadata(), 36, 1);
    String json = minorMetadata.toJson();
    assertTrue(json, json.contains("\"minApiLevelMajor\":36"));
    assertTrue(json, json.contains("\"minApiLevelMinor\":1"));
    R8BuildMetadata roundTripped = R8BuildMetadata.fromJson(json);
    assertNotNull(roundTripped);
    ApiTest.verifyR8OptionsMetadata(roundTripped.getOptionsMetadata(), 36, 1);
  }

  @Test
  public void testL8() throws Exception {
    new ApiTest(ApiTest.PARAMETERS).testL8();
  }

  @Test
  public void testBackportedMethodList() throws Exception {
    new ApiTest(ApiTest.PARAMETERS).testBackportedMethodList();
  }

  @Test
  public void testDesugaredMethodsList() throws Exception {
    new ApiTest(ApiTest.PARAMETERS).testDesugaredMethodsList();
  }

  @Test
  public void testUnsupportedApiLevelDiagnostic() throws Exception {
    new ApiTest(ApiTest.PARAMETERS).testUnsupportedApiLevelDiagnostic();
  }

  @Test
  public void testUnsupportedMinApiMinorLevelDiagnostic() throws Exception {
    boolean originalAllowMinApiMinorLevels = InternalOptions.allowMinApiMinorLevels;
    try {
      InternalOptions.allowMinApiMinorLevels = false;
      List<Diagnostic> errors = new ArrayList<>();
      assertThrows(
          CompilationFailedException.class,
          () ->
              new ApiTest(ApiTest.PARAMETERS)
                  .runWithMinorApiLevel(
                      new DiagnosticsHandler() {
                        @Override
                        public void error(Diagnostic error) {
                          errors.add(error);
                        }
                      }));
      assertEquals(1, errors.size());
      assertTrue(errors.get(0) instanceof UnsupportedMinApiMinorLevelDiagnostic);
      assertNotNull(errors.get(0).getDiagnosticMessage());
    } finally {
      InternalOptions.allowMinApiMinorLevels = originalAllowMinApiMinorLevels;
    }
  }

  public static class ApiTest extends CompilerApiTest {

    public ApiTest(Object parameters) {
      super(parameters);
    }

    public D8BuildMetadata runD8(int major, int minor) throws Exception {
      List<D8BuildMetadata> metadataList = new ArrayList<>();
      D8.run(
          D8Command.builder()
              .addClassProgramData(getBytesForClass(getMockClass()), Origin.unknown())
              .addLibraryFiles(getJava8RuntimeJar())
              .setMinApiLevel(major, minor)
              .setBuildMetadataConsumer(metadataList::add)
              .setProgramConsumer(DexIndexedConsumer.emptyConsumer())
              .build());
      assertEquals(1, metadataList.size());
      return metadataList.get(0);
    }

    @Test
    public void testD8() throws Exception {
      D8BuildMetadata metadata = runD8(33, 0);
      verifyD8OptionsMetadata(metadata.getOptionsMetadata(), 33, 0);
      String json = metadata.toJson();
      assertTrue(json, json.contains("\"minApiLevelMajor\":33"));
      assertTrue(json, json.contains("\"minApiLevelMinor\":0"));
      D8BuildMetadata roundTripped = D8BuildMetadata.fromJson(json);
      assertNotNull(roundTripped);
      verifyD8OptionsMetadata(roundTripped.getOptionsMetadata(), 33, 0);

      // Verify fromJson reads minApiLevelMajor/Minor rather than falling back to minApiLevel.
      String minorJson =
          json.replace("\"minApiLevel\":\"33\"", "\"minApiLevel\":\"35\"")
              .replace("\"minApiLevelMajor\":33", "\"minApiLevelMajor\":36")
              .replace("\"minApiLevelMinor\":0", "\"minApiLevelMinor\":1");
      D8BuildMetadata minorMetadata = D8BuildMetadata.fromJson(minorJson);
      assertNotNull(minorMetadata);
      D8OptionsMetadata minorOptions = minorMetadata.getOptionsMetadata();
      assertNotNull(minorOptions);
      assertEquals("35", minorOptions.getMinApiLevel());
      assertEquals(36, minorOptions.getMinApiLevelMajor());
      assertEquals(1, minorOptions.getMinApiLevelMinor());
    }

    static void verifyD8OptionsMetadata(D8OptionsMetadata options, int major, int minor) {
      assertNotNull(options);
      assertEquals(Integer.toString(major), options.getMinApiLevel());
      assertEquals(major, options.getMinApiLevelMajor());
      assertEquals(minor, options.getMinApiLevelMinor());
    }

    public R8BuildMetadata runR8(int major, int minor) throws Exception {
      List<R8BuildMetadata> metadataList = new ArrayList<>();
      R8.run(
          R8Command.builder()
              .addClassProgramData(getBytesForClass(getMockClass()), Origin.unknown())
              .addProguardConfiguration(getKeepMainRules(getMockClass()), Origin.unknown())
              .addLibraryFiles(getJava8RuntimeJar())
              .setMinApiLevel(major, minor)
              .setBuildMetadataConsumer(metadataList::add)
              .setProgramConsumer(DexIndexedConsumer.emptyConsumer())
              .build());
      assertEquals(1, metadataList.size());
      return metadataList.get(0);
    }

    @Test
    public void testR8() throws Exception {
      R8BuildMetadata metadata = runR8(33, 0);
      verifyR8OptionsMetadata(metadata.getOptionsMetadata(), 33, 0);
      String json = metadata.toJson();
      assertTrue(json, json.contains("\"minApiLevelMajor\":33"));
      assertTrue(json, json.contains("\"minApiLevelMinor\":0"));
      R8BuildMetadata roundTripped = R8BuildMetadata.fromJson(json);
      assertNotNull(roundTripped);
      verifyR8OptionsMetadata(roundTripped.getOptionsMetadata(), 33, 0);

      // Verify fromJson reads minApiLevelMajor/Minor rather than falling back to minApiLevel.
      String minorJson =
          json.replace("\"minApiLevel\":\"33\"", "\"minApiLevel\":\"35\"")
              .replace("\"minApiLevelMajor\":33", "\"minApiLevelMajor\":36")
              .replace("\"minApiLevelMinor\":0", "\"minApiLevelMinor\":1");
      R8BuildMetadata minorMetadata = R8BuildMetadata.fromJson(minorJson);
      assertNotNull(minorMetadata);
      R8OptionsMetadata minorOptions = minorMetadata.getOptionsMetadata();
      assertNotNull(minorOptions);
      assertEquals("35", minorOptions.getMinApiLevel());
      assertEquals(36, minorOptions.getMinApiLevelMajor());
      assertEquals(1, minorOptions.getMinApiLevelMinor());
    }

    static void verifyR8OptionsMetadata(R8OptionsMetadata options, int major, int minor) {
      assertNotNull(options);
      assertEquals(Integer.toString(major), options.getMinApiLevel());
      assertEquals(major, options.getMinApiLevelMajor());
      assertEquals(minor, options.getMinApiLevelMinor());
    }

    @Test
    public void testL8() throws Exception {
      L8Command command = L8Command.builder().setMinApiLevel(33, 0).setPrintHelp(true).build();
      assertTrue(command.isPrintHelp());
    }

    @Test
    public void testBackportedMethodList() throws Exception {
      List<String> methods = new ArrayList<>();
      BackportedMethodList.run(
          BackportedMethodListCommand.builder()
              .setMinApiLevel(33, 0)
              .setConsumer(
                  new StringConsumer() {
                    @Override
                    public void accept(String string, DiagnosticsHandler handler) {
                      methods.add(string);
                    }
                  })
              .build());
      assertFalse(methods.isEmpty());
    }

    @Test
    public void testDesugaredMethodsList() throws Exception {
      List<String> methods = new ArrayList<>();
      DesugaredMethodsList.run(
          DesugaredMethodsListCommand.builder(new DiagnosticsHandler() {})
              .setMinApi(33, 0)
              .setOutputConsumer(
                  new StringConsumer() {
                    @Override
                    public void accept(String string, DiagnosticsHandler handler) {
                      methods.add(string);
                    }
                  })
              .build());
      assertFalse(methods.isEmpty());
    }

    @Test
    public void testUnsupportedApiLevelDiagnostic() throws Exception {
      List<Diagnostic> warnings = new ArrayList<>();
      D8Command.builder(
              new DiagnosticsHandler() {
                @Override
                public void warning(Diagnostic warning) {
                  warnings.add(warning);
                }
              })
          .addClassProgramData(getBytesForClass(getMockClass()), Origin.unknown())
          .addLibraryFiles(getJava8RuntimeJar())
          .setMinApiLevel(1000, 0)
          .setProgramConsumer(DexIndexedConsumer.emptyConsumer())
          .build();
      assertEquals(1, warnings.size());
      assertTrue(warnings.get(0) instanceof UnsupportedAndroidApiLevelDiagnostic);
      assertNotNull(warnings.get(0).getDiagnosticMessage());
    }

    public void runWithMinorApiLevel(DiagnosticsHandler handler) throws Exception {
      D8Command.builder(handler)
          .addClassProgramData(getBytesForClass(getMockClass()), Origin.unknown())
          .addLibraryFiles(getJava8RuntimeJar())
          .setMinApiLevel(36, 1)
          .setProgramConsumer(DexIndexedConsumer.emptyConsumer())
          .build();
    }

    @Test
    public void testUnsupportedMinApiMinorLevelDiagnostic() throws Exception {
      assertNotNull(UnsupportedMinApiMinorLevelDiagnostic.class);
      List<Diagnostic> errors = new ArrayList<>();
      try {
        runWithMinorApiLevel(
            new DiagnosticsHandler() {
              @Override
              public void error(Diagnostic error) {
                errors.add(error);
              }
            });
        assertTrue(errors.isEmpty());
      } catch (CompilationFailedException expected) {
        assertEquals(1, errors.size());
        assertTrue(errors.get(0) instanceof UnsupportedMinApiMinorLevelDiagnostic);
        assertNotNull(errors.get(0).getDiagnosticMessage());
      }
    }
  }
}
