// Copyright (c) 2023, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import org.gradle.plugin.devel.tasks.ValidatePlugins

plugins {
  `kotlin-dsl`
  `java-gradle-plugin`
}

dependencies {
  implementation(libs.asm)
  implementation(libs.commonmark)
  implementation(libs.commonmarkExtGfmTables)
  implementation(libs.commonmarkExtYamlFrontMatter)
  implementation(libs.errorproneGradlePlugin)
  implementation(libs.retryGradlePlugin)
  implementation(libs.gson)
  implementation(libs.kotlinGradlePlugin)
  implementation(libs.protobufGradlePlugin)
  implementation(libs.spdxGradlePlugin)
  implementation(libs.androidxTracingDriverWire)
}

gradlePlugin {
  plugins.register("dependencies-plugin") {
    id = "dependencies-plugin"
    implementationClass = "DependenciesPlugin"
  }
  plugins.register("r8-conventions") {
    id = "r8-conventions"
    implementationClass = "R8ConventionPlugin"
  }
  plugins.register("r8-compiler-conventions") {
    id = "r8-compiler-conventions"
    implementationClass = "R8CompilerConventionPlugin"
  }
  plugins.register("r8-dependency-flavors") {
    id = "r8-dependency-flavors"
    implementationClass = "R8DependencyFlavorsPlugin"
  }
  plugins.register("r8-test-conventions") {
    id = "r8-test-conventions"
    implementationClass = "R8TestConventionPlugin"
  }
  plugins.register("r8-non-java8-test-conventions") {
    id = "r8-non-java8-test-conventions"
    implementationClass = "R8NonJava8TestConventionPlugin"
  }
  plugins.register("r8-settings") {
    id = "r8-settings"
    implementationClass = "R8SettingsPlugin"
  }
  plugins.register("test-runtime-data-dep") {
    id = "test-runtime-data-dep"
    implementationClass = "TestRuntimeDataDepPlugin"
  }
}

kotlin {
  compilerOptions {
    // Remove this when R8 upgrades to KGP 2.4
    freeCompilerArgs.add("-Xskip-metadata-version-check")
  }
  explicitApi()
}

tasks.withType<ValidatePlugins>().configureEach {
  enableStricterValidation.set(true)
  failOnWarning.set(true)
}
