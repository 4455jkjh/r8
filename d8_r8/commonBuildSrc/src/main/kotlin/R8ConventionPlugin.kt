// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import com.google.protobuf.gradle.ProtobufExtension
import com.google.protobuf.gradle.ProtobufPlugin
import net.ltgt.gradle.errorprone.ErrorPronePlugin
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.plugin.KotlinBasePluginWrapper

public class R8ConventionPlugin : Plugin<Project> {
  override fun apply(target: Project) {
    target.plugins.configureEach {
      when (this) {
        is JavaPlugin -> {
          target.extensions.getByType<JavaPluginExtension>().apply {
            // Compile using newer compiler for performance and other improvements
            toolchain { languageVersion.set(JavaLanguageVersion.of(25)) }
            withSourcesJar()
          }
          target.tasks.withType<JavaCompile>().configureEach {
            options.release.set(JvmCompatibility.release)
          }
        }
        is KotlinBasePluginWrapper -> {
          target.extensions.getByType<KotlinJvmProjectExtension>().apply {
            explicitApi()
            compilerOptions {
              jvmTarget.set(JvmTarget.fromTarget(JvmCompatibility.release.toString()))
              languageVersion.set(KotlinVersion.KOTLIN_2_2)
              apiVersion.set(KotlinVersion.KOTLIN_2_2)
              coreLibrariesVersion = "2.2.21"
            }
          }
        }
        is ProtobufPlugin -> {
          val protoc = target.getLibraryByName("protoc")
          target.extensions.getByType<ProtobufExtension>().apply {
            protoc { artifact = "${protoc.module}:${protoc.version}" }
          }
        }
        is ErrorPronePlugin -> target.configureErrorProneForJavaCompile()
      }
    }
  }
}
