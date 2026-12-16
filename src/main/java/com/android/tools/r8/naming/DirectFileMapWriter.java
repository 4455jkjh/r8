// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.naming;

import com.android.tools.r8.BaseCompilerCommandUtils;
import com.android.tools.r8.errors.CompilationError;
import com.android.tools.r8.naming.ProguardMapSupplier.ProguardMapId;
import com.android.tools.r8.naming.ProguardMapSupplier.ProguardMapIdBuilder;
import com.android.tools.r8.origin.PathOrigin;
import com.android.tools.r8.utils.ExceptionDiagnostic;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.internal.StringUtils;
import com.android.tools.r8.utils.internal.exceptions.Unreachable;
import com.google.common.base.Strings;
import com.google.common.base.Utf8;
import com.google.common.hash.Hashing;
import com.google.common.hash.HashingOutputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Streams a Proguard mapping file directly to a regular seekable UTF-8 file in a single pass,
 * hashing the post-preamble body with SHA-256 and patching the marker preamble at offset 0 on
 * {@link #finish()}.
 */
class DirectFileMapWriter implements AutoCloseable {

  private final InternalOptions options;
  private final SeekableByteChannel channel;
  private final OutputStream bufferedOut;
  private final HashingOutputStream hashingOut;
  private final byte[] placeholderMarker;
  private boolean finished;
  private boolean closed;

  static DirectFileMapWriter open(Path outputPath, InternalOptions options, List<String> preamble)
      throws IOException {
    ProguardMapId placeholderId = createPlaceholderId(options);
    byte[] placeholderMarker = encodeMarkerPreamble(options, placeholderId);
    byte[] existingPreamble = StringUtils.unixLines(preamble).getBytes(StandardCharsets.UTF_8);
    Path parent = outputPath.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    SeekableByteChannel channel =
        Files.newByteChannel(
            outputPath,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING);
    try {
      OutputStream bufferedOut =
          new BufferedOutputStream(
              Channels.newOutputStream(channel),
              BaseCompilerCommandUtils.getFileConsumerOutputBufferSize());
      // Write the marker placeholder and preamble before wrapping in HashingOutputStream so
      // SHA-256 covers only the post-preamble mapping body.
      bufferedOut.write(placeholderMarker);
      bufferedOut.write(existingPreamble);
      HashingOutputStream hashingOut = new HashingOutputStream(Hashing.sha256(), bufferedOut);
      return new DirectFileMapWriter(options, channel, bufferedOut, hashingOut, placeholderMarker);
    } catch (Throwable t) {
      try (channel) {
        throw t;
      }
    }
  }

  private DirectFileMapWriter(
      InternalOptions options,
      SeekableByteChannel channel,
      OutputStream bufferedOut,
      HashingOutputStream hashingOut,
      byte[] placeholderMarker) {
    this.options = options;
    this.channel = channel;
    this.bufferedOut = bufferedOut;
    this.hashingOut = hashingOut;
    this.placeholderMarker = placeholderMarker;
  }

  void writeBytes(byte[] bytes) throws IOException {
    checkWritable();
    hashingOut.write(bytes);
  }

  void writeString(String content) throws IOException {
    checkWritable();
    hashingOut.write(content.getBytes(StandardCharsets.UTF_8));
  }

  ProguardMapId finish() throws IOException {
    checkWritable();
    finished = true;
    // Drain buffered body bytes before seeking back to offset 0 to overwrite the marker preamble.
    bufferedOut.flush();
    String hash = hashingOut.hash().toString();
    ProguardMapId proguardMapId = ProguardMapIdBuilder.buildFromHash(hash, options.mapIdProvider);
    byte[] realMarker = encodeMarkerPreamble(options, proguardMapId);
    if (realMarker.length != placeholderMarker.length) {
      if (options.mapIdProvider != null) {
        throw new CompilationError(
            "MapIdProvider returned map id with UTF-8 byte length "
                + Utf8.encodedLength(proguardMapId.getId())
                + ", expected "
                + options.mapIdProvider.length());
      }
      throw new Unreachable(
          "Expected marker preamble length "
              + placeholderMarker.length
              + ", got "
              + realMarker.length);
    }
    channel.position(0);
    bufferedOut.write(realMarker);
    bufferedOut.flush();
    return proguardMapId;
  }

  @Override
  public void close() throws IOException {
    closed = true;
    // Intentionally close the channel directly without flushing bufferedOut so error paths do not
    // flush partial writes; finish() already flushes on the normal path.
    channel.close();
  }

  private void checkWritable() {
    if (closed) {
      throw new IllegalStateException("DirectFileMapWriter is already closed");
    }
    if (finished) {
      throw new IllegalStateException("DirectFileMapWriter is already finished");
    }
  }

  static ProguardMapId createPlaceholderId(InternalOptions options) {
    int idLength =
        options.mapIdProvider != null
            ? options.mapIdProvider.length()
            : ProguardMapSupplier.PG_MAP_ID_LENGTH;
    String placeholderIdValue = Strings.repeat("0", idLength);
    String placeholderHash = Strings.repeat("0", ProguardMapSupplier.PG_MAP_ID_LENGTH);
    return new ProguardMapId(placeholderIdValue, placeholderHash);
  }

  static ProguardMapId handleIOException(Path outputPath, InternalOptions options, IOException e) {
    options.reporter.error(new ExceptionDiagnostic(e, new PathOrigin(outputPath)));
    options.reporter.failIfPendingErrors();
    // Only reachable if a DiagnosticsHandler downgrades the error.
    return createPlaceholderId(options);
  }

  private static byte[] encodeMarkerPreamble(InternalOptions options, ProguardMapId proguardMapId) {
    return StringUtils.unixLines(
            ProguardMapSupplier.createMarkerInfo(proguardMapId, options).toPreamble())
        .getBytes(StandardCharsets.UTF_8);
  }
}
