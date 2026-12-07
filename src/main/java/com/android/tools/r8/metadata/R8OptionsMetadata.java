// Copyright (c) 2024, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.metadata;

import com.android.tools.r8.keepanno.annotations.KeepForApi;

@KeepForApi
public interface R8OptionsMetadata {

  /** Returns API modeling metadata, or null if API modeling is disabled. */
  R8ApiModelingMetadata getApiModelingMetadata();

  /**
   * Returns keep annotations metadata, or null if the underlying metadata is generated with a
   * version of R8 that does not emit {@link R8KeepAnnotationsMetadata}. This was added in R8
   * 9.1.26-dev.
   */
  R8KeepAnnotationsMetadata getKeepAnnotationsMetadata();

  /** Returns keep attributes metadata, or null if no ProGuard configuration is provided. */
  R8KeepAttributesMetadata getKeepAttributesMetadata();

  /** Returns library desugaring metadata, or null if library desugaring is disabled. */
  R8LibraryDesugaringMetadata getLibraryDesugaringMetadata();

  @Deprecated
  String getMinApiLevel();

  /** Returns the minimum major API level, or -1 if not compiling to dex. */
  int getMinApiLevelMajor();

  /** Returns the minimum minor API level, or -1 if not compiling to dex. */
  int getMinApiLevelMinor();

  boolean hasObfuscationDictionary();

  boolean hasClassObfuscationDictionary();

  boolean hasPackageObfuscationDictionary();

  boolean isAccessModificationEnabled();

  boolean isDebugModeEnabled();

  boolean isFlattenPackageHierarchyEnabled();

  boolean isObfuscationEnabled();

  boolean isOptimizationsEnabled();

  boolean isProGuardCompatibilityModeEnabled();

  boolean isProtoLiteOptimizationEnabled();

  boolean isRepackageClassesEnabled();

  boolean isShrinkingEnabled();
}
