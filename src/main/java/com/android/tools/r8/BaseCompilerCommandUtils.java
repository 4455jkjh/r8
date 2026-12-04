// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8;

import com.android.tools.r8.utils.Reporter;
import com.android.tools.r8.utils.UncheckedApiLevel;
import com.android.tools.r8.utils.internal.FileUtils;
import com.android.tools.r8.utils.internal.exceptions.Unreachable;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.function.Consumer;

public class BaseCompilerCommandUtils {

  public static InternalProgramOutputPathConsumer createProgramOutputConsumer(
      Path path, OutputMode mode, boolean consumeDataResources) {
    if (mode == OutputMode.DexIndexed) {
      return FileUtils.isArchive(path)
          ? new DexIndexedConsumer.ArchiveConsumer(path, consumeDataResources)
          : new DexIndexedConsumer.DirectoryConsumer(path, consumeDataResources);
    }
    if (mode == OutputMode.DexFilePerClass) {
      if (FileUtils.isArchive(path)) {
        return new DexFilePerClassFileConsumer.ArchiveConsumer(path, consumeDataResources) {
          @Override
          public boolean combineSyntheticClassesWithPrimaryClass() {
            return false;
          }
        };
      } else {
        return new DexFilePerClassFileConsumer.DirectoryConsumer(path, consumeDataResources) {
          @Override
          public boolean combineSyntheticClassesWithPrimaryClass() {
            return false;
          }
        };
      }
    }
    if (mode == OutputMode.DexFilePerClassFile) {
      return FileUtils.isArchive(path)
          ? new DexFilePerClassFileConsumer.ArchiveConsumer(path, consumeDataResources)
          : new DexFilePerClassFileConsumer.DirectoryConsumer(path, consumeDataResources);
    }
    if (mode == OutputMode.ClassFile) {
      return (InternalProgramOutputPathConsumer)
          createClassFileProgramOutputConsumer(path, consumeDataResources);
    }
    throw new Unreachable("Unexpected output mode: " + mode);
  }

  public static ClassFileConsumer createClassFileProgramOutputConsumer(
      Path path, boolean consumeDataResources) {
    return FileUtils.isArchive(path)
        ? new ClassFileConsumer.ArchiveConsumer(path, consumeDataResources)
        : new ClassFileConsumer.DirectoryConsumer(path, consumeDataResources);
  }

  // Bridge to avoid public methods in @KeepForApi classes.
  public static UncheckedApiLevel getUncheckedMinApiLevel(
      BaseCompilerCommand.Builder<?, ?> builder) {
    return builder.getUncheckedMinApiLevel();
  }

  // Bridge to avoid public methods in @KeepForApi classes.
  public static void setMinApiLevel(
      BaseCompilerCommand.Builder<?, ?> builder, UncheckedApiLevel minApiLevel) {
    builder.setMinApiLevel(minApiLevel);
  }

  // Bridge to avoid public methods in @KeepForApi classes.
  public static void validateMinApiLevel(
      UncheckedApiLevel minApiLevel, Reporter reporter, Consumer<UncheckedApiLevel> setter) {
    BaseCommand.validateMinApiLevel(minApiLevel, reporter, setter);
  }

  /**
   * Returns the output path if {@code mapConsumer} is an unwrapped UTF-8 {@link
   * MapConsumer.FileConsumer}, allowing direct single-pass file writing, or {@code null} otherwise.
   */
  // Bridge to avoid public methods in @KeepForApi classes.
  public static Path getSingleUtf8OutputPath(MapConsumer mapConsumer) {
    // Exact class check ensures subclasses overriding accept()/finished() are not bypassed.
    if (mapConsumer == null || mapConsumer.getClass() != MapConsumer.FileConsumer.class) {
      return null;
    }
    MapConsumer.FileConsumer fileConsumer = (MapConsumer.FileConsumer) mapConsumer;
    if (fileConsumer.hasForwardingConsumer()
        || !fileConsumer.getEncoding().equals(StandardCharsets.UTF_8)) {
      return null;
    }
    return fileConsumer.getOutputPath();
  }

  // Bridge to avoid public methods in @KeepForApi classes.
  public static int getFileConsumerOutputBufferSize() {
    return MapConsumer.FileConsumer.OUTPUT_BUFFER_SIZE;
  }
}
