// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

plugins {
  `java-library`
  id("r8-conventions")
  id("r8-dependency-flavors")
  id("dependencies-plugin")
  id("net.ltgt.errorprone")
}

dependencies { implementationExternal(libs.asm) }

java {
  sourceSets.main.configure {
    java.srcDir(getRoot().resolveAll("src", "library_desugar_undesugarer", "java"))
  }
}

configurations.consumable("undesugarerJar") { outgoing.artifact(tasks.named("jar")) }

tasks {
  register<JavaExec>("undesugarJdk11Library") {
    mainClass.set(
      "com.android.tools.r8.desugar.desugaredlibrary.jdk11.DesugaredLibraryJDK11Undesugarer"
    )
    classpath = sourceSets.main.get().runtimeClasspath
  }
}
