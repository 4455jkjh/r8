// Copyright (c) 2023, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import org.gradle.api.JavaVersion

plugins {
  `java-library`
  id("dependencies-plugin")
  id("r8-test-conventions")
}

val root = getRoot()

java {
  sourceSets.test.configure { java { srcDir(root.resolveAll("src", "test", "bootstrap")) } }
  sourceCompatibility = JavaVersion.VERSION_1_8
  targetCompatibility = JavaVersion.VERSION_1_8
  toolchain { languageVersion = JavaLanguageVersion.of(JvmCompatibility.release) }
}

val distR8WithRelocatedDepsScope = configurations.dependencyScope("distR8WithRelocatedDepsScope")
val distR8WithRelocatedDeps =
  configurations.resolvable("distR8WithRelocatedDeps") {
    extendsFrom(distR8WithRelocatedDepsScope.get())
  }
val distSwissArmyKnifeScope = configurations.dependencyScope("distSwissArmyKnifeScope")
val distSwissArmyKnife =
  configurations.resolvable("distSwissArmyKnife") { extendsFrom(distSwissArmyKnifeScope.get()) }

val distDepsFilesScope = configurations.dependencyScope("distDepsFilesScope")
val distDepsFiles =
  configurations.resolvable("distDepsFiles") { extendsFrom(distDepsFilesScope.get()) }

dependencies {
  distR8WithRelocatedDepsScope(project(":dist", "r8WithRelocatedDeps"))
  distSwissArmyKnifeScope(project(":swissarmyknife", "swissArmyKnifeJar"))
  distDepsFilesScope(project(":dist", "filteredDepsJarConfig"))
  implementationInternal(project(":main"))
  runtimeOnlyData(TestRuntimeData.KEEPANNO_ANDROIDX_ANNOTATIONS_JAR)
  runtimeOnlyData(TestRuntimeData.JAVA_8_RUNTIME)
}

tasks {
  withType<Test> {
    TestingState.setUpTestingState(this)
    dependsOn(distR8WithRelocatedDeps, distSwissArmyKnife, distDepsFiles)
    systemProperty("R8_DEPS", distDepsFiles.get().asPath)
    systemProperty(
      "TEST_DATA_LOCATION",
      layout.buildDirectory.dir("classes/java/test").get().toString(),
    )
    systemProperty(
      "TESTBASE_DATA_LOCATION",
      project.provider {
        project(":testbase")
          .tasks
          .named<JavaCompile>("compileJava")
          .get()
          .outputs
          .files
          .asPath
          .split(File.pathSeparator)[0]
      },
    )
    systemProperty("R8_SWISS_ARMY_KNIFE", distSwissArmyKnife.get().singleFile)
    systemProperty("R8_WITH_RELOCATED_DEPS", distR8WithRelocatedDeps.get().singleFile)
    systemProperty("BUILD_PROP_R8_RUNTIME_PATH", distR8WithRelocatedDeps.get().singleFile)
  }

  register<Jar>("assembleTestJar") {
    from(sourceSets.test.get().output)
    // TODO(b/296486206): Seems like IntelliJ has a problem depending on test source sets.
    archiveFileName.set("not_named_tests_bootstrap.jar")
  }
}

configurations.consumable("testJar") { outgoing.artifact(tasks.named("assembleTestJar")) }
