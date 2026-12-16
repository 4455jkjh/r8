// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

plugins {
  `java-library`
  id("r8-compiler-conventions")
  id("dependencies-plugin")
}

val srcDir = getRoot().resolveAll("src", "keepanno_annotations", "java")

java { sourceSets.main.configure { java.srcDir(srcDir) } }

val jarTask =
  tasks.named<Jar>("jar") {
    destinationDirectory.set(getRoot().resolveAll("build", "libs"))
    archiveFileName.set("keepanno-annotations.jar")
  }

tasks {
  register<Jar>("legacyJar") {
    from(sourceSets.main.get().output)
    destinationDirectory.set(getRoot().resolveAll("build", "libs"))
    archiveFileName.set("keepanno-annotations-legacy.jar")
  }
}

configurations.consumable("keepannoAnnotationsJar") { outgoing.artifact(jarTask) }
