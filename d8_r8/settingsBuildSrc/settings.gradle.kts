// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

dependencyResolutionManagement {
  repositories {
    maven { url = uri("../../third_party/dependencies") }
    maven { url = uri("../../third_party/dependencies_plugin") }
  }
  versionCatalogs { create("libs") { from(files("../../gradle/libs.versions.toml")) } }
}

rootProject.name = "settings-build-src"
