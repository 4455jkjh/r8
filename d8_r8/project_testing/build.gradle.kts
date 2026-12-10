// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

plugins {
  base
  id("dependencies-plugin")
}

val docSymbolJarsScope = configurations.dependencyScope("docSymbolJarsScope")
val docSymbolJars =
  configurations.resolvableFlavor("docSymbolJars", R8Flavor.INTERNAL, docSymbolJarsScope)
val testbaseJarScope = configurations.dependencyScope("testbaseJarScope")
val testbaseJar = configurations.resolvable("testbaseJar") { extendsFrom(testbaseJarScope.get()) }
val testSourceDirsScope = configurations.dependencyScope("testSourceDirsScope")
val testSourceDirsConfig =
  configurations.resolvable("testSourceDirsConfig") { extendsFrom(testSourceDirsScope.get()) }

dependencies {
  docSymbolJarsScope(project(":main"))
  testbaseJarScope(project(":testbase", "testJar"))
  testSourceDirsScope(project(":test", "testSourceDirsElements"))
}

val root = getRoot()

val checkDocReferences =
  tasks.register<CheckDocReferencesTask>("checkDocReferences") {
    repoRoot.set(root)
    symbolJars.from(docSymbolJars, testbaseJar)
    testSourceDirs.from(testSourceDirsConfig)
    rootGuideFiles.from(root.resolve("AGENTS.md"), root.resolve("GEMINI.md"))
    docFiles.from(
      root.resolve("BUILD.md"),
      fileTree(root.resolve("doc")) {
        include("*.md")
        exclude("*.template.md")
      },
      fileTree(root.resolve(".agents/skills")) { include("**/*.md") },
    )
    extraAnchorDocs.from(root.resolve("README.md"))
  }

tasks.named("check") { dependsOn(checkDocReferences) }

// Intentionally not wired into `check` (which runs in run_presubmit.py): it is heavy and only
// relevant for build changes, since it only checks that all output tasks run.
tasks.register("checkOutputs") {
  group = "verification"
  description = "Builds all distribution, archive, tool, and test-assembly outputs without tests."
  dependsOn(
    // Distribution and archive outputs.
    ":dist:consolidatedLicense",
    ":dist:r8WithRelocatedDeps",
    ":dist:r8AssistantLib",
    ":dist:keepAnnoToolsWithRelocatedDeps",
    ":dist:keepAnnoToolsLib",
    ":dist:processKeepRulesLibWithRelocatedDeps",
    ":dist:spdxSbom",
    ":swissarmyknife:jar",
    ":threading_blocking:jar",
    ":threading_single_threaded:jar",
    ":keepanno:keepAnnoAnnotationsJar",
    ":keepanno:keepAnnoLegacyAnnotationsJar",
    ":keepanno:keepAnnoAndroidXAnnotationsJar",
    ":keepanno:keepAnnoAnnotationsDoc",
    ":test:packageSources",
    // Standalone tool and library desugaring outputs.
    ":tools:jar",
    ":library_desugar:jar",
    ":library_desugar_undesugarer:jar",
    // Test and benchmark assembly outputs (without running tests).
    ":test:prepareTestArtifactsForR8LibWithRelocatedDeps",
    ":test:prepareTestArtifactsNoR8Lib",
    ":test:unzipRewrittenTestsForR8LibNoDeps",
    ":test:rewriteTestBaseForR8LibNoDeps",
    ":test:prepareStableBenchmark",
    ":tests_java_8:desugar:javaBaseExtensionJar",
  )
}
