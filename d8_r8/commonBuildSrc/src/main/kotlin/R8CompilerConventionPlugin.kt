// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.tasks.compile.JavaCompile
import org.jetbrains.kotlin.gradle.plugin.KotlinBasePluginWrapper
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

/**
 * Convention plugin for Java/Kotlin modules that contribute code to the R8 compiler.
 *
 * Applies both `r8-conventions` (JVM/Kotlin/Protobuf/ErrorProne toolchain setup) and
 * `r8-dependency-flavors`, and publishes the module's jar, compiled class directories, and sources
 * jars into the corresponding flavor configurations.
 */
public class R8CompilerConventionPlugin : Plugin<Project> {
  override fun apply(target: Project) {
    target.pluginManager.apply("r8-conventions")
    target.pluginManager.apply("r8-dependency-flavors")
    target.plugins.configureEach {
      when (this) {
        is JavaPlugin -> {
          target.configurations.named("internalElements") {
            outgoing.artifact(target.tasks.named("jar"))
          }
          target.configurations.named("internalClassesElements") {
            outgoing.artifact(
              target.tasks.named("compileJava", JavaCompile::class.java).map {
                it.destinationDirectory
              }
            )
          }
          target.configurations.named("internalSourcesElements") {
            outgoing.artifact(target.tasks.named("sourcesJar"))
          }
        }
        is KotlinBasePluginWrapper -> {
          target.configurations.named("internalClassesElements") {
            outgoing.artifact(
              target.tasks.named("compileKotlin", KotlinCompile::class.java).map {
                it.destinationDirectory
              }
            )
          }
        }
      }
    }
  }
}
