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
