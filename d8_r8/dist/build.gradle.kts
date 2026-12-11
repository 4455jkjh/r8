// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import com.google.gson.Gson
import java.net.URI
import java.nio.file.Files.readString
import java.nio.file.Paths
import java.util.UUID
import org.gradle.api.tasks.bundling.Jar
import org.spdx.sbom.gradle.SpdxSbomTask
import org.spdx.sbom.gradle.extensions.DefaultSpdxSbomTaskExtension
import org.spdx.sbom.gradle.project.ProjectInfo

plugins {
  `java-base`
  id("dependencies-plugin")
  id("org.spdx.sbom")
}

if (project.hasProperty("spdxVersion")) {
  project.version = project.property("spdxVersion")!!
}

val compilerModulesScope = configurations.dependencyScope("compilerModulesScope")
val protoJarsConfig =
  configurations.resolvableFlavor("protoJarsConfig", R8Flavor.PROTO, compilerModulesScope)
val externalDepsScope = configurations.dependencyScope("externalDepsScope")
val externalDepsConfig =
  configurations.resolvableFlavor(
    "externalDepsConfig",
    R8Flavor.EXTERNAL,
    compilerModulesScope,
    externalDepsScope,
  )

spdxSbom {
  targets {
    create("r8") {
      configurations.set(listOf("externalDepsConfig"))
      scm {
        uri.set("https://r8.googlesource.com/r8/")
        if (project.hasProperty("spdxRevision")) {
          revision.set(project.property("spdxRevision").toString())
        }
      }
      document {
        name.set("R8 Compiler Suite")
        // Generate version 5 UUID from fixed namespace UUID and name generated from revision
        // (git hash) and artifact name.
        if (project.hasProperty("spdxRevision")) {
          namespace.set(
            "https://spdx.google/" +
              uuid5(
                UUID.fromString("df17ea25-709b-4edc-8dc1-d3ca82c74e8e"),
                project.property("spdxRevision").toString() + "-r8",
              )
          )
        }
        creator.set("Organization: Google LLC")
        packageSupplier.set("Organization: Google LLC")
      }
    }
  }
}

val keepAnnoApiExternalScope = configurations.dependencyScope("keepAnnoApiExternalScope")
val keepAnnoApiExternalConfig =
  configurations.resolvableFlavor(
    "keepAnnoApiExternalConfig",
    R8Flavor.API_EXTERNAL,
    keepAnnoApiExternalScope,
  )
val keepAnnoDepsJarScope = configurations.dependencyScope("keepAnnoDepsJarScope")
val keepAnnoDepsJarConfig =
  configurations.resolvable("keepAnnoDepsJarConfig") { extendsFrom(keepAnnoDepsJarScope.get()) }
val keepAnnoToolsJarScope = configurations.dependencyScope("keepAnnoToolsJarScope")
val keepAnnoToolsJarConfig =
  configurations.resolvable("keepAnnoToolsJarConfig") { extendsFrom(keepAnnoToolsJarScope.get()) }

val assistantJarScope = configurations.dependencyScope("assistantJarScope")
val assistantJarConfig =
  configurations.resolvable("assistantJarConfig") { extendsFrom(assistantJarScope.get()) }
val r8RuntimeScope = configurations.dependencyScope("r8RuntimeScope")
val r8RuntimeConfig = resolvableRuntimeClasspath("r8RuntimeConfig", r8RuntimeScope)
val mainResourcesScope = configurations.dependencyScope("mainResourcesScope")
val mainResourcesConfig =
  configurations.resolvable("mainResourcesConfig") { extendsFrom(mainResourcesScope.get()) }
val swissArmyKnifeScope = configurations.dependencyScope("swissArmyKnifeScope")
val swissArmyKnifeConfig =
  configurations.resolvable("swissArmyKnifeConfig") { extendsFrom(swissArmyKnifeScope.get()) }

dependencies {
  compilerModulesScope(project(":swissarmyknife"))
  externalDepsScope(project(":threading_blocking"))
  externalDepsScope(project(":threading_single_threaded"))
  assistantJarScope(project(":assistant", "assistantJar"))
  r8RuntimeScope(project(":main"))
  r8RuntimeScope(project(":threading_blocking"))
  keepAnnoApiExternalScope(project(":keepanno"))
  keepAnnoDepsJarScope(project(":keepanno", "keepannoDepsJar"))
  keepAnnoToolsJarScope(project(":keepanno", "keepannoToolsJar"))
  mainResourcesScope(project(":main", "mainResources"))
  swissArmyKnifeScope(project(":swissarmyknife", "swissArmyKnifeJar"))
}

val depsJarFilesScope = configurations.dependencyScope("depsJarFilesScope")

configurations.consumable("depsJarFiles") { extendsFrom(depsJarFilesScope.get()) }

val depsFiles = configurations.consumable("depsFiles") { extendsFrom(depsJarFilesScope.get()) }

fun relocateDepsExceptAsm(pkg: String): List<String> {
  return listOf(
    "--map",
    "android.aapt.**->${pkg}.android.aapt",
    "--map",
    "androidx.annotation.**->${pkg}.androidx.annotation",
    "--map",
    "androidx.collection.**->${pkg}.androidx.collection",
    "--map",
    "androidx.tracing.**->${pkg}.androidx.tracing",
    "--map",
    "com.android.**->${pkg}.com.android",
    "--map",
    "com.android.zipflinger.**->${pkg}.com.android.zipflinger",
    "--map",
    "com.google.common.**->${pkg}.com.google.common",
    "--map",
    "com.google.errorprone.**->${pkg}.com.google.errorprone",
    "--map",
    "com.google.gson.**->${pkg}.com.google.gson",
    "--map",
    "com.google.thirdparty.**->${pkg}.com.google.thirdparty",
    "--map",
    "com.squareup.wire.**->${pkg}.com.squareup.wire",
    "--map",
    "it.unimi.dsi.fastutil.**->${pkg}.it.unimi.dsi.fastutil",
    "--map",
    "kotlin.**->${pkg}.jetbrains.kotlin",
    "--map",
    "kotlinx.**->${pkg}.jetbrains.kotlinx",
    "--map",
    "okio.**->${pkg}.okio",
    "--map",
    "org.jetbrains.**->${pkg}.org.jetbrains",
    "--map",
    "org.intellij.**->${pkg}.org.intellij",
    "--map",
    "org.checkerframework.**->${pkg}.org.checkerframework",
    "--map",
    "com.google.j2objc.**->${pkg}.com.google.j2objc",
    "--map",
    "com.google.protobuf.**->${pkg}.com.google.protobuf",
    "--map",
    "perfetto.protos.**->${pkg}.perfetto.protos",
    "--map",
    "org.jspecify.annotations.**->${pkg}.org.jspecify.annotations",
    "--map",
    "_COROUTINE.**->${pkg}._COROUTINE",
  )
}

tasks {
  val filteredDepsJar =
    register<Jar>("filteredDepsJar") {
      from(zipTrees(externalDepsConfig))
      exclude("**/*.proto")
      exclude("versions-offline/**")
      archiveFileName.set("r8-deps-merged.jar")
      destinationDirectory.set(layout.buildDirectory.dir("libs"))
      duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }

  val distProjectPath = project.path
  withType<SpdxSbomTask> {
    taskExtension.set(
      object : DefaultSpdxSbomTaskExtension() {
        // Internal R8 subprojects are packaged into the distribution jar and are not meaningful as
        // standalone SPDX packages; returning false omits them while keeping their transitive
        // external dependencies attached directly to :dist.
        override fun shouldCreatePackageForProject(projectInfo: ProjectInfo): Boolean =
          projectInfo.path == distProjectPath

        override fun mapRepoUri(input: URI?, moduleId: ModuleVersionIdentifier): URI? {

          // Locate the file origin.json with URL for download location.
          fun getOriginJson(): java.nio.file.Path {
            var repositoryDir =
              moduleId.group.replace('.', '/') + "/" + moduleId.name + "/" + moduleId.version
            return Paths.get("third_party", "dependencies", repositoryDir, "origin.json")
          }

          // Simple data model of the content of origin.json generated by the tool to download
          // and create a local repository. E.g.:
          /*
              {
                "artifacts": [
                  {
                    "file": "org/ow2/asm/asm/9.5/asm-9.5.pom",
                    "repo": "https://repo1.maven.org/maven2/",
                    "artifact": "org.ow2.asm:asm:pom:9.5"
                  },
                  {
                    "file": "org/ow2/asm/asm/9.5/asm-9.5.jar",
                    "repo": "https://repo1.maven.org/maven2/",
                    "artifact": "org.ow2.asm:asm:jar:9.5"
                  }
                ]
              }
          */
          data class Artifact(val file: String, val repo: String, val artifact: String)
          data class Artifacts(val artifacts: List<Artifact>)

          // Read origin.json.
          val json = readString(getOriginJson())
          val artifacts = Gson().fromJson(json, Artifacts::class.java)
          return URI.create(artifacts.artifacts.get(0).repo)
        }
      }
    )
  }

  val consolidatedLicense =
    register<ConsolidatedLicenseTask>("consolidatedLicense") {
      r8License = File(getRootDir(), "LICENSE")
      libraryLicenseMap = File(getRootDir(), "LIBRARY-LICENSE")
      libraryLicenses = File(getRootDir(), "library-licensing")
      // The artifacts that are included in the dependencies jar.
      dependencies =
        externalDepsConfig.flatMap { config ->
          config.incoming.artifacts.resolvedArtifacts.map { artifacts ->
            artifacts
              .mapNotNull {
                val compId = it.id.componentIdentifier
                if (compId is ModuleComponentIdentifier) {
                  "${compId.group}:${compId.module}"
                } else null
              }
              .sorted()
          }
        }
      consolidatedOutputFile = File(getRootDir(), "build/generatedLicense/LICENSE")
    }

  dependencies {
    add(depsJarFilesScope.name, files(filteredDepsJar))
    add(depsJarFilesScope.name, project(":threading_blocking", "threadingModuleJar"))
    add(depsJarFilesScope.name, project(":threading_single_threaded", "threadingModuleJar"))
  }

  configurations.consumable("filteredDepsJarConfig") { outgoing.artifact(filteredDepsJar) }

  artifacts { add(depsFiles.name, consolidatedLicense) }

  val depsJarFilesConfig =
    configurations.resolvable("depsJarFilesConfig") { extendsFrom(depsJarFilesScope.get()) }

  // Jar containing all 3p deps, plus R8 threading modules.
  val depsJar =
    register<Zip>("depsJar") {
      from(zipTrees(depsJarFilesConfig))
      from(consolidatedLicense)
      include("**/*.class")
      include("META-INF/services/kotlin.metadata.internal.extensions.MetadataExtensions")
      include("LICENSE")
      exclude("**/module-info.class")
      exclude("javax/annotation/**")
      exclude("wireless/**")
      exclude("META-INF/versions/**")

      // Disabling compression makes this step go from 4s -> 2s as of Nov 2025,
      // as measured by "gradle --profile".
      entryCompression = ZipEntryCompression.STORED

      duplicatesStrategy = DuplicatesStrategy.EXCLUDE
      archiveFileName.set("deps.jar")
    }

  val protoJar =
    register<Zip>("protoJar") {
      from(zipTrees(protoJarsConfig))
      exclude("META-INF/**")
      archiveFileName.set("proto.jar")
      destinationDirectory.set(File(getRootDir(), "build/libs"))
    }

  configurations.consumable("protoJar") { outgoing.artifact(protoJar) }

  val r8WithRelocatedDepsManifest =
    register<Jar>("r8WithRelocatedDepsManifest") {
      manifest { attributes["Main-Class"] = "com.android.tools.r8.SwissArmyKnife" }
      archiveFileName.set("r8-manifest.jar")
    }

  val r8WithRelocatedDeps =
    register<SwissArmyKnifeTask>("r8WithRelocatedDeps") {
      outputs.doNotCacheIf("Large standalone artifact (~50MB)") { true }
      swissArmyKnifeClasspath.from(swissArmyKnifeConfig, depsJar)
      compiler = "relocator"
      inputFiles.from(depsJar)
      inputFiles.from(protoJar)
      inputFiles.from(mainResourcesConfig)
      inputFiles.from(r8WithRelocatedDepsManifest)
      inputNoResFiles.from(swissArmyKnifeConfig)
      val pkg = "com.android.tools.r8"
      extraArgs =
        listOf(
          "--map",
          "com.android.tools.r8.**->${pkg}",
          "--map",
          "com.android.tools.r8.keepanno.annotations.**->${pkg}.keepanno.annotations",
          "--map",
          "com.android.tools.r8.keepanno.**->${pkg}.relocated.keepanno",
          "--map",
          "org.objectweb.asm.**->${pkg}.org.objectweb.asm",
        ) + relocateDepsExceptAsm(pkg) + listOf("--map-diagnostics", "warning", "error")
      outputFile = File(getRootDir(), "build/libs/r8.jar")
    }

  configurations.consumable("r8WithRelocatedDeps") {
    outgoing.artifact(r8WithRelocatedDeps.flatMap { it.outputFile })
  }

  val compileAssistantRuntimeDex =
    register<CompileAssistantRuntimeDexTask>("compileAssistantRuntimeDex") {
      d8Classpath.from(r8RuntimeConfig)
      assistantJar.from(assistantJarConfig)
      runtimeDex = File(rootDir, "build/libs/assistant-runtime.dex")
    }

  configurations.consumable("assistantRuntimeDex") {
    outgoing.artifact(compileAssistantRuntimeDex.flatMap { it.runtimeDex })
  }

  val r8AssistantLib =
    project
      .registerStampedR8Library(
        name = "r8AssistantLib",
        outputJar = File(rootDir, "build/libs/r8-assistantlib.jar"),
        r8compilerClasspath = r8WithRelocatedDeps.flatMap { it.outputFile },
      ) {
        inputJar = r8WithRelocatedDeps.flatMap { it.outputFile }
        assistantRuntimeDex = compileAssistantRuntimeDex.flatMap { it.runtimeDex }
        mainClass = "com.android.tools.r8.R8Assistant"
        pgConfigs.from(File(rootDir, "src/main/keep_assistant.txt"))
        pgConfigIncludes.from(File(rootDir, "src/main/dontwarn.txt"))
        enableKeepAnnotations = false
      }
      .task

  configurations.consumable("r8AssistantLib") {
    outgoing.artifact(r8AssistantLib.flatMap { it.outputJar })
  }

  val keepAnnoToolsWithRelocatedDeps =
    register<SwissArmyKnifeTask>("keepAnnoToolsWithRelocatedDeps") {
      outputs.doNotCacheIf("Large standalone artifact (~8MB)") { true }
      swissArmyKnifeClasspath.from(swissArmyKnifeConfig, depsJar)
      compiler = "relocator"
      inputNoResFiles.from(keepAnnoDepsJarConfig)
      inputNoResFiles.from(keepAnnoToolsJarConfig)
      val pkg = "com.android.tools.r8.keepanno"
      extraArgs =
        listOf("--map", "com.android.tools.r8.keepanno.**->${pkg}") +
          relocateDepsExceptAsm(pkg) +
          listOf("--map-diagnostics", "warning", "error")
      outputFile = File(getRootDir(), "build/libs/keepanno-tools.jar")
    }

  project.registerStampedR8Library(
    name = "keepAnnoToolsLib",
    outputJar = File(rootDir, "build/libs/keepanno-toolslib.jar"),
    r8compilerClasspath = r8WithRelocatedDeps.flatMap { it.outputFile },
  ) {
    inputJar = keepAnnoToolsWithRelocatedDeps.flatMap { it.outputFile }
    pgConfigs.from(File(rootDir, "src/keepanno/keep.txt"))
    inputClasspath.from(keepAnnoApiExternalConfig)
    enableKeepAnnotations = true
  }

  val processKeepRulesLibWithRelocatedDeps =
    project
      .registerStampedR8Library(
        name = "processKeepRulesLibWithRelocatedDeps",
        outputJar = File(rootDir, "build/libs/processkeepruleslib.jar"),
        r8compilerClasspath = r8WithRelocatedDeps.flatMap { it.outputFile },
      ) {
        inputJar = r8WithRelocatedDeps.flatMap { it.outputFile }
        pgConfigs.from(File(rootDir, "src/main/keep_processkeeprules.txt"))
        pgConfigIncludes.from(File(rootDir, "src/main/dontwarn.txt"))
        enableKeepAnnotations = false
      }
      .task

  configurations.consumable("processKeepRulesLibWithRelocatedDeps") {
    outgoing.artifact(processKeepRulesLibWithRelocatedDeps.flatMap { it.outputJar })
  }
}
