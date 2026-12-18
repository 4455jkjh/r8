// Copyright (c) 2023, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import org.gradle.api.GradleException

rootProject.name = "d8-r8"

// third_party/gradle, third_party/dependencies, third_party/dependencies_plugin, and the bootstrap
// JDKs are downloaded and populated by running 'tools/gradle.py'.
pluginManagement {
  // Verify that Python-managed bootstrap dependencies (see tools/gradle.py ensure_deps() and
  // tools/jdk.py ALL_JDKS) match their checked-in .tar.gz.sha1 files before resolving plugins,
  // included builds, or dependencies. Direct Gradle invocations (e.g. from IntelliJ) bypass
  // tools/gradle.py and would otherwise fail with cryptic resolution or configuration-cache errors.
  val osName = providers.systemProperty("os.name").orElse("").get().lowercase()
  val jdkOsDir =
    when {
      "linux" in osName -> "linux"
      "mac" in osName || "darwin" in osName -> "osx"
      "win" in osName -> "windows"
      else -> null
    }
  val bootstrapDeps = buildList {
    add("third_party/gradle")
    add("third_party/dependencies")
    add("third_party/dependencies_plugin")
    if (jdkOsDir != null) {
      // Keep in sync with ALL_JDKS in tools/jdk.py.
      for (jdk in listOf("openjdk-9.0.4", "jdk-11", "jdk-17", "jdk-21", "jdk-25")) {
        add("third_party/openjdk/$jdk/$jdkOsDir")
      }
    }
  }
  val staleDeps = mutableListOf<String>()
  for (depPath in bootstrapDeps) {
    val sha1Path = "$depPath.tar.gz.sha1"
    val sha1Text =
      providers.fileContents(layout.settingsDirectory.file(sha1Path)).asText.orNull?.trim()
        ?: continue
    if (sha1Text.isEmpty()) {
      throw GradleException("Empty sha1 file: $sha1Path")
    }
    val successPath = "$depPath.success"
    val successText =
      providers.fileContents(layout.settingsDirectory.file(successPath)).asText.orNull?.trim()
    val outputDir = layout.settingsDirectory.dir(depPath).asFile
    when {
      successText == null -> staleDeps.add("  - $depPath (missing $successPath)")
      successText.isEmpty() -> staleDeps.add("  - $depPath (empty $successPath)")
      successText != sha1Text ->
        staleDeps.add("  - $depPath (found $successText, expected $sha1Text)")
      !outputDir.isDirectory -> staleDeps.add("  - $depPath (directory missing)")
    }
  }
  if (staleDeps.isNotEmpty()) {
    throw GradleException(
      buildString {
        appendLine("Bootstrap third_party dependencies are missing or out of date:")
        staleDeps.forEach { appendLine(it) }
        append("Run 'tools/gradle.py' (e.g. 'tools/gradle.py help') to update them.")
      }
    )
  }

  repositories {
    maven { url = uri("third_party/dependencies") }
    maven { url = uri("third_party/dependencies_plugin") }
  }
  includeBuild("d8_r8/settingsBuildSrc")
  includeBuild("d8_r8/commonBuildSrc")
}

plugins {
  id("r8-build-cache")
  id("r8-settings")
}

dependencyResolutionManagement { repositories { maven { url = uri("third_party/dependencies") } } }

/**
 * path is a path to the folder containing the project, while projectPath is the gradle name (e.g.
 * :utils).
 */
private fun includeProject(path: String, projectPath: String) {
  val name = projectPath.removePrefix(":")
  val dir = "${path}${name.replace(":", "/")}"
  include(projectPath)
  project(projectPath).projectDir = file(dir)
}

fun includeProject(projectPath: String) {
  includeProject("d8_r8/", projectPath)
}

fun includeTestProject(projectPath: String) {
  includeProject("d8_r8/test_modules/", projectPath)
}

includeProject(":third_party")

includeProject(":assistant")

includeProject(":keepradius")

includeProject(":keepradius_proto")

includeProject(":keepanno")

includeProject(":keepanno_annotations")

includeProject(":keepanno_annotations_androidx")

includeProject(":libanalyzer")

includeProject(":libanalyzer_proto")

includeProject(":main")

includeProject(":threading")

includeProject(":threading_blocking")

includeProject(":threading_single_threaded")

includeProject(":utils")

includeProject(":dist")

includeProject(":library_desugar")

includeProject(":library_desugar_undesugarer")

includeProject(":swissarmyknife")

includeProject(":test")

includeProject(":project_testing")

includeProject(":tools")

includeTestProject(":testbase")

includeTestProject(":tests_bootstrap")

includeTestProject(":tests_java_8")

includeTestProject(":tests_java_8:apimodel")

includeTestProject(":tests_java_8:classmerging")

includeTestProject(":tests_java_8:debug")

includeTestProject(":tests_java_8:ir")

includeTestProject(":tests_java_8:shaking")

includeTestProject(":tests_java_8:desugar")

includeTestProject(":tests_java_8:naming")

includeTestProject(":tests_java_8:kotlin")

includeTestProject(":tests_java_8:keepanno")

includeTestProject(":tests_java_8:retrace")

includeTestProject(":tests_java_8:optimize")

includeTestProject(":tests_java_8:regress")

includeTestProject(":tests_java_8:resolution")

includeTestProject(":tests_java_11")

includeTestProject(":tests_java_17")

includeTestProject(":tests_java_21")

includeTestProject(":tests_java_25")
