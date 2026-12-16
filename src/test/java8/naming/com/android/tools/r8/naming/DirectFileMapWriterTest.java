// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.naming;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

import com.android.tools.r8.Diagnostic;
import com.android.tools.r8.DiagnosticsLevel;
import com.android.tools.r8.MapIdEnvironment;
import com.android.tools.r8.MapIdProvider;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestDiagnosticMessagesImpl;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.dex.Marker.Tool;
import com.android.tools.r8.errors.CompilationError;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.naming.ProguardMapSupplier.ProguardMapId;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.Reporter;
import com.google.common.base.Strings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public final class DirectFileMapWriterTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public DirectFileMapWriterTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Test
  public void directFileMapWriter_writeAfterFinish_throwsIllegalStateException() throws Exception {
    Path out = temp.newFolder().toPath().resolve("out.map");
    IllegalStateException ex;
    try (DirectFileMapWriter writer =
        DirectFileMapWriter.open(out, newD8Options(), Collections.emptyList())) {
      writer.writeString("com.example.A -> a:\n");
      writer.finish();

      ex = assertThrows(IllegalStateException.class, () -> writer.writeString("extra\n"));
    }

    assertThat(ex.getMessage(), containsString("already finished"));
  }

  @Test
  public void directFileMapWriter_finishAfterFinish_throwsIllegalStateException() throws Exception {
    Path out = temp.newFolder().toPath().resolve("out.map");
    IllegalStateException ex;
    try (DirectFileMapWriter writer =
        DirectFileMapWriter.open(out, newD8Options(), Collections.emptyList())) {
      writer.finish();

      ex = assertThrows(IllegalStateException.class, writer::finish);
    }

    assertThat(ex.getMessage(), containsString("already finished"));
  }

  @Test
  public void directFileMapWriter_writeAfterClose_throwsIllegalStateException() throws Exception {
    Path out = temp.newFolder().toPath().resolve("out.map");
    DirectFileMapWriter writer =
        DirectFileMapWriter.open(out, newD8Options(), Collections.emptyList());
    writer.close();

    IllegalStateException ex =
        assertThrows(
            IllegalStateException.class,
            () -> writer.writeBytes("com.example.A -> a:\n".getBytes(StandardCharsets.UTF_8)));

    assertThat(ex.getMessage(), containsString("already closed"));
  }

  @Test
  public void directFileMapWriter_finishAfterClose_throwsIllegalStateException() throws Exception {
    Path out = temp.newFolder().toPath().resolve("out.map");
    DirectFileMapWriter writer =
        DirectFileMapWriter.open(out, newD8Options(), Collections.emptyList());
    writer.close();

    IllegalStateException ex = assertThrows(IllegalStateException.class, writer::finish);

    assertThat(ex.getMessage(), containsString("already closed"));
  }

  @Test
  public void directFileMapWriter_closeWithoutFinish_doesNotFlushBufferedBody() throws Exception {
    Path out = temp.newFolder().toPath().resolve("out.map");

    try (DirectFileMapWriter writer =
        DirectFileMapWriter.open(out, newD8Options(), Collections.emptyList())) {
      writer.writeString("com.example.Unflushed -> a:\n");
    }

    String written = new String(Files.readAllBytes(out), StandardCharsets.UTF_8);
    assertFalse(written.contains("com.example.Unflushed"));
  }

  @Test
  public void directFileMapWriter_multiByteUtf8MapIdExceedsDeclaredLength_throwsCompilationError()
      throws Exception {
    Path out = temp.newFolder().toPath().resolve("out.map");
    InternalOptions options = newD8Options();
    options.mapIdProvider =
        new MapIdProvider() {
          @Override
          public String get(MapIdEnvironment environment) {
            // 4 chars, 8 UTF-8 bytes — catches char-length vs UTF-8 byte-length bugs.
            return "\u00E9\u00E9\u00E9\u00E9";
          }

          @Override
          public int length() {
            return 4;
          }
        };
    CompilationError ex;
    try (DirectFileMapWriter writer =
        DirectFileMapWriter.open(out, options, Collections.emptyList())) {
      writer.writeString("com.example.A -> a:\n");

      ex = assertThrows(CompilationError.class, writer::finish);
    }

    assertThat(ex.getMessage(), containsString("UTF-8 byte length 8, expected 4"));
  }

  @Test
  public void directFileMapWriter_handleIOExceptionWithDowngradingHandler_returnsPlaceholderId()
      throws Exception {
    Path out = temp.newFolder().toPath().resolve("out.map");
    TestDiagnosticMessagesImpl diagnostics =
        new TestDiagnosticMessagesImpl() {
          @Override
          public DiagnosticsLevel modifyDiagnosticsLevel(
              DiagnosticsLevel level, Diagnostic diagnostic) {
            return DiagnosticsLevel.WARNING;
          }
        };
    InternalOptions options = new InternalOptions(new DexItemFactory(), new Reporter(diagnostics));
    options.tool = Tool.D8;

    ProguardMapId result =
        DirectFileMapWriter.handleIOException(out, options, new IOException("simulated disk full"));

    diagnostics.assertOnlyWarnings();
    assertEquals(Strings.repeat("0", ProguardMapSupplier.PG_MAP_ID_LENGTH), result.getId());
    assertEquals(Strings.repeat("0", ProguardMapSupplier.PG_MAP_ID_LENGTH), result.getHash());
  }

  private static InternalOptions newD8Options() {
    InternalOptions options = new InternalOptions();
    options.tool = Tool.D8;
    return options;
  }
}
