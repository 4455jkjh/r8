// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

plugins {
  `java-library`
  id("r8-conventions")
  id("r8-dependency-flavors")
  // Kotlin version is fixed by create_local_maven_dependencies.py
  id("org.jetbrains.kotlin.jvm")
  id("dependencies-plugin")
}

val srcDir = getRoot().resolveAll("src", "keepanno_annotations_androidx", "kotlin")

kotlin { sourceSets.named("main") { kotlin.srcDir(srcDir) } }

val jarTask =
  tasks.named<Jar>("jar") {
    exclude("META-INF/*.kotlin_module")
    destinationDirectory.set(getRoot().resolveAll("build", "libs"))
    archiveFileName.set("keepanno-annotations-androidx.jar")
  }

configurations.consumable("keepannoAndroidXAnnotationsJar") { outgoing.artifact(jarTask) }
