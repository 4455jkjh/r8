// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import org.gradle.plugin.devel.tasks.ValidatePlugins

// Written in Java (without kotlin-dsl) for fast cold plugin compilation, since this included
// build configures the remote build cache and therefore cannot itself use it.
plugins { `java-gradle-plugin` }

dependencies {
  implementation(libs.gcpGradlePlugin) {
    // When create_local_maven_with_dependencies.py tries to import
    // androidx.build.gradle.gcpbuildcache:gcpbuildcache:1.0.2
    // it fails to pull in org.jetbrains.kotlin:kotlin-stdlib-common:2.2.21 that is a .pom file
    // without any jar. To work around it, we exclude it here.
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-common")
    // Avoid upgrading jackson-core to 2.18.2, whose jackson-bom forces spdx-gradle-plugin's
    // jackson-databind/dataformat to 2.18.2 (only 2.15.0 is vendored in dependencies_plugin).
    exclude(group = "com.fasterxml.jackson.core")
    exclude(group = "com.fasterxml.jackson.dataformat")
  }
  runtimeOnly("com.fasterxml.jackson.core:jackson-core:2.15.0")
}

gradlePlugin {
  plugins.register("r8-build-cache") {
    id = "r8-build-cache"
    implementationClass = "R8BuildCacheSettingsPlugin"
  }
}

tasks.withType<ValidatePlugins>().configureEach {
  enableStricterValidation.set(true)
  failOnWarning.set(true)
}
