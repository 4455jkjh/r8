// Copyright (c) 2024, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.metadata.impl;

import com.android.tools.r8.keepanno.annotations.KeepForApi;
import com.android.tools.r8.keepanno.annotations.KeepItemKind;

@KeepForApi(kind = KeepItemKind.ONLY_MEMBERS)
public interface D8R8OptionsMetadata<
    ApiModelingMetadata, LibraryDesugaringMetadata extends D8R8LibraryDesugaringMetadata> {

  /** Returns API modeling metadata, or null if API modeling is disabled. */
  ApiModelingMetadata getApiModelingMetadata();

  /** Returns library desugaring metadata, or null if library desugaring is disabled. */
  LibraryDesugaringMetadata getLibraryDesugaringMetadata();

  @Deprecated
  String getMinApiLevel();

  /** Returns the minimum major API level, or -1 if not compiling to dex. */
  int getMinApiLevelMajor();

  /** Returns the minimum minor API level, or -1 if not compiling to dex. */
  int getMinApiLevelMinor();

  boolean isDebugModeEnabled();
}
