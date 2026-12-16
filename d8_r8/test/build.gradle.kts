// Copyright (c) 2023, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import javax.inject.Inject
import org.gradle.api.file.FileSystemOperations
import org.gradle.kotlin.dsl.register

plugins {
  `java-library`
  jacoco
  id("r8-conventions")
  id("r8-dependency-flavors")
  id("dependencies-plugin")
  id("test-runtime-data-dep")
}

configure<JacocoPluginExtension> {
  reportsDirectory.set(getRoot().resolveAll("build", "reports", "jacoco"))
}

val r8LibArtifactName = "r8lib.jar"
val r8LibNoDepsArtifactName = "r8lib-exclude-deps.jar"
val r8LibPartitionMapName = "r8lib.jar_map.zip"
val r8WithRelocatedDepsArtifactName = "r8.jar"
val processKeepRulesArtifactName = "processkeepruleslib.jar"
val r8AssistantLibArtifactName = "r8-assistantlib.jar"
val swissArmyKnifeArtifactName = "r8-full-exclude-deps.jar"
val keepAnnoAndroidXAnnotationsArtifactName = "keepanno-annotations-androidx.jar"
val rewrittenTestBaseArtifactName = "r8libtestbase-cf.jar"
val prebuiltKeepAnnoToolsJar =
  getRoot().resolveAll("d8_r8", "keepanno", "build", "libs", "keepanno-tools.jar")
val prebuiltKeepAnnoAndroidXAnnotationsJar =
  getRoot().resolveAll("build", "libs", keepAnnoAndroidXAnnotationsArtifactName)
val prebuiltUndesugarerJar =
  getRoot()
    .resolveAll(
      "d8_r8",
      "library_desugar_undesugarer",
      "build",
      "libs",
      "library_desugar_undesugarer.jar",
    )

val testJarsScope = configurations.dependencyScope("testJarsScope")
val testJars = configurations.resolvable("testJars") { extendsFrom(testJarsScope.get()) }

val testbaseTestJarsScope = configurations.dependencyScope("testbaseTestJarsScope")
val testbaseTestJars =
  configurations.resolvable("testbaseTestJars") { extendsFrom(testbaseTestJarsScope.get()) }

val mainDepsJarFilesScope = configurations.dependencyScope("mainDepsJarFilesScope")
val mainDepsJarFilesConfig =
  configurations.resolvable("mainDepsJarFilesConfig") { extendsFrom(mainDepsJarFilesScope.get()) }
val mainProtoJarScope = configurations.dependencyScope("mainProtoJarScope")
val mainProtoJarConfig =
  configurations.resolvable("mainProtoJarConfig") { extendsFrom(mainProtoJarScope.get()) }
val threadingModulesScope = configurations.dependencyScope("threadingModulesScope")

val keepAnnoToolsJarScope = configurations.dependencyScope("keepAnnoToolsJarScope")
val keepAnnoAndroidXAnnotationsJarScope =
  configurations.dependencyScope("keepAnnoAndroidXAnnotationsJarScope")
val undesugarerJarScope = configurations.dependencyScope("undesugarerJarScope")
val testDepsJarsScope = configurations.dependencyScope("testDepsJarsScope")
val testDepsJars =
  configurations.resolvableFlavor("testDepsJars", R8Flavor.EXTERNAL, testDepsJarsScope)
val r8LibTestDeps =
  configurations.resolvableFlavor(
    "r8LibTestDeps",
    R8Flavor.EXTERNAL,
    testDepsJarsScope,
    keepAnnoToolsJarScope,
    keepAnnoAndroidXAnnotationsJarScope,
    undesugarerJarScope,
  )
// Extra classpath jars needed alongside r8lib-exclude-deps.jar when generating keep rules,
// rewriting tests, and running tests (omits keepanno-tools since swissarmyknife bundles it,
// and includes proto.jar + threading modules which are excluded from swissarmyknife).
val r8LibNoDepsTestDeps =
  configurations.resolvableFlavor(
    "r8LibNoDepsTestDeps",
    R8Flavor.EXTERNAL,
    testDepsJarsScope,
    keepAnnoAndroidXAnnotationsJarScope,
    undesugarerJarScope,
    mainProtoJarScope,
    threadingModulesScope,
  )
val prebuiltR8LibTestDeps =
  files(
    testDepsJars,
    prebuiltKeepAnnoToolsJar,
    prebuiltKeepAnnoAndroidXAnnotationsJar,
    prebuiltUndesugarerJar,
  )

val assistantJarScope = configurations.dependencyScope("assistantJarScope")
val assistantJarConfig =
  configurations.resolvable("assistantJarConfig") { extendsFrom(assistantJarScope.get()) }
val r8AssistantLibScope = configurations.dependencyScope("r8AssistantLibScope")
val r8AssistantLibConfig =
  configurations.resolvable("r8AssistantLibConfig") { extendsFrom(r8AssistantLibScope.get()) }
val r8WithRelocatedDepsScope = configurations.dependencyScope("r8WithRelocatedDepsScope")
val r8WithRelocatedDepsConfig =
  configurations.resolvable("r8WithRelocatedDepsConfig") {
    extendsFrom(r8WithRelocatedDepsScope.get())
  }
val processKeepRulesLibWithRelocatedDepsScope =
  configurations.dependencyScope("processKeepRulesLibWithRelocatedDepsScope")
val processKeepRulesLibWithRelocatedDepsConfig =
  configurations.resolvable("processKeepRulesLibWithRelocatedDepsConfig") {
    extendsFrom(processKeepRulesLibWithRelocatedDepsScope.get())
  }
val swissArmyKnifeScope = configurations.dependencyScope("swissArmyKnifeScope")
val swissArmyKnifeConfig =
  configurations.resolvable("swissArmyKnifeConfig") { extendsFrom(swissArmyKnifeScope.get()) }

val coverageExecScope = configurations.dependencyScope("coverageExecScope")
val coverageExecConfig =
  configurations.resolvable("coverageExecConfig") { extendsFrom(coverageExecScope.get()) }
val testSourceDirsScope = configurations.dependencyScope("testSourceDirsScope")

configurations.consumable("testSourceDirsElements") { extendsFrom(testSourceDirsScope.get()) }

val internalClassesConfig = configurations.named("internalClassesConfig")
val internalSourcesConfig = configurations.named("internalSourcesConfig")

dependencies {
  implementation(project(":libanalyzer"))
  implementation(project(":main"))
  implementation(project(":threading_blocking"))
  implementation(project(":threading_single_threaded"))
  mainProtoJarScope(project(":dist", "protoJar"))
  threadingModulesScope(project(":threading_blocking", "threadingModuleJar"))
  threadingModulesScope(project(":threading_single_threaded", "threadingModuleJar"))
  assistantJarScope(project(":assistant", "assistantJar"))
  r8AssistantLibScope(project(":dist", "r8AssistantLib"))
  r8WithRelocatedDepsScope(project(":dist", "r8WithRelocatedDeps"))
  processKeepRulesLibWithRelocatedDepsScope(
    project(":dist", "processKeepRulesLibWithRelocatedDeps")
  )
  swissArmyKnifeScope(project(":swissarmyknife", "swissArmyKnifeJar"))
  keepAnnoToolsJarScope(project(":keepanno", "keepannoToolsJar"))
  keepAnnoAndroidXAnnotationsJarScope(
    project(":keepanno_annotations_androidx", "keepannoAndroidXAnnotationsJar")
  )
  undesugarerJarScope(project(":library_desugar_undesugarer", "undesugarerJar"))
  coverageExecScope(project(":tests_java_8", "jacocoExecElements"))
  coverageExecScope(project(":tests_java_11", "jacocoExecElements"))
  coverageExecScope(project(":tests_java_17", "jacocoExecElements"))
  coverageExecScope(project(":tests_java_21", "jacocoExecElements"))
  coverageExecScope(project(":tests_java_25", "jacocoExecElements"))
  coverageExecScope(project(":tests_bootstrap", "jacocoExecElements"))
  testSourceDirsScope(project(":tests_java_8", "testSourceDirsElements"))
  testSourceDirsScope(project(":tests_java_11", "testSourceDirsElements"))
  testSourceDirsScope(project(":tests_java_17", "testSourceDirsElements"))
  testSourceDirsScope(project(":tests_java_21", "testSourceDirsElements"))
  testSourceDirsScope(project(":tests_java_25", "testSourceDirsElements"))
  testSourceDirsScope(project(":tests_bootstrap", "testSourceDirsElements"))
  testJarsScope(project(":tests_java_8", "testJar"))
  testJarsScope(project(":tests_java_11", "testJar"))
  testJarsScope(project(":tests_java_17", "testJar"))
  testJarsScope(project(":tests_java_21", "testJar"))
  testJarsScope(project(":tests_java_25", "testJar"))
  testJarsScope(project(":tests_bootstrap", "testJar"))
  testbaseTestJarsScope(project(":testbase", "testJar"))
  testDepsJarsScope(project(":tests_java_8"))
  testDepsJarsScope(project(":tests_java_11"))
  testDepsJarsScope(project(":tests_java_17"))
  testDepsJarsScope(project(":tests_java_21"))
  testDepsJarsScope(project(":tests_java_25"))
  testDepsJarsScope(project(":tests_bootstrap"))
  runtimeOnlyDataFrom(":testbase")
  runtimeOnlyDataFrom(":tests_java_8")
  runtimeOnlyDataFrom(":tests_java_11")
  runtimeOnlyDataFrom(":tests_java_17")
  runtimeOnlyDataFrom(":tests_java_21")
  runtimeOnlyDataFrom(":tests_java_25")
  runtimeOnlyDataFrom(":tests_bootstrap")
  mainDepsJarFilesScope(project(":dist", "depsJarFiles"))
}

fun Provider<out Configuration>.singleRegularFile(): Provider<RegularFile> =
  layout.file(flatMap { it.elements }.map { it.single().asFile })

tasks {
  withType<Exec> { doFirst { println("Executing command: ${commandLine.joinToString(" ")}") } }

  "clean" {
    dependsOn(":testbase:clean")
    dependsOn(":tests_bootstrap:clean")
    dependsOn(":tests_java_8:clean")
    dependsOn(":tests_java_11:clean")
    dependsOn(":tests_java_17:clean")
    dependsOn(":tests_java_21:clean")
    dependsOn(":tests_java_25:clean")
  }

  val packageTests =
    register<Jar>("packageTests") {
      from(zipTrees(testJars))
      exclude("META-INF/*.kotlin_module", "**/*.kotlin_metadata")
      destinationDirectory.set(getRoot().resolveAll("build", "libs"))
      archiveFileName.set("r8tests.jar")
    }

  val packageTestBase =
    register<Jar>("packageTestBase") {
      from(zipTrees(testbaseTestJars))
      exclude("META-INF/*.kotlin_module", "**/*.kotlin_metadata")
      destinationDirectory.set(getRoot().resolveAll("build", "libs"))
      archiveFileName.set("r8test_base.jar")
    }

  fun SwissArmyKnifeTask.executeRelocator(jarProvider: TaskProvider<Jar>, artifactName: String) {
    swissArmyKnifeClasspath.from(r8WithRelocatedDepsConfig)
    compiler = "relocator"
    inputFiles.from(jarProvider)
    outputFile = layout.buildDirectory.file("libs/$artifactName")
    extraArgs =
      listOf("--map", "kotlin.metadata.**->com.android.tools.r8.jetbrains.kotlin.metadata")
  }

  // When testing R8 lib with relocated deps we must relocate kotlin.metadata in the tests, since
  // types from kotlin.metadata are used on the R8 main/R8 test boundary.
  //
  // This is not needed when testing R8 lib excluding deps since we simply include the deps on the
  // classpath at runtime.
  val relocateTestsForR8LibWithRelocatedDeps =
    register<SwissArmyKnifeTask>("relocateTestsForR8LibWithRelocatedDeps") {
      outputs.doNotCacheIf("Large test jar (~23MB)") { true }
      executeRelocator(packageTests, "r8tests-relocated.jar")
    }

  val relocateTestBaseForR8LibWithRelocatedDeps =
    register<SwissArmyKnifeTask>("relocateTestBaseForR8LibWithRelocatedDeps") {
      executeRelocator(packageTestBase, "r8testbase-relocated.jar")
    }

  fun SwissArmyKnifeTask.generateKeepRulesForR8Lib(
    targetJars: FileCollection,
    testJars: FileCollection,
    testDeps: FileCollection,
    artifactName: String,
  ) {
    swissArmyKnifeClasspath.from(r8WithRelocatedDepsConfig)
    compiler = "tracereferences"
    useLibJdk(Jdk.JDK_25)
    libs.from(testDeps, mainDepsJarFilesConfig)
    targets.from(targetJars)
    sources.from(testJars)
    outputFile = layout.buildDirectory.file("libs/$artifactName")
    extraArgs = listOf("--keep-rules", "--allowobfuscation")
    obfuscateAllEnums = true
  }

  val generateKeepRulesForR8LibWithRelocatedDeps =
    register<SwissArmyKnifeTask>("generateKeepRulesForR8LibWithRelocatedDeps") {
      generateKeepRulesForR8Lib(
        files(r8WithRelocatedDepsConfig),
        files(
          relocateTestsForR8LibWithRelocatedDeps.flatMap { it.outputFile },
          relocateTestBaseForR8LibWithRelocatedDeps.flatMap { it.outputFile },
        ),
        files(r8LibTestDeps),
        "generated-keep-rules-r8lib.txt",
      )
    }

  val generateKeepRulesForR8LibNoDeps =
    register<SwissArmyKnifeTask>("generateKeepRulesForR8LibNoDeps") {
      generateKeepRulesForR8Lib(
        files(swissArmyKnifeConfig),
        files(packageTests.flatMap { it.archiveFile }, packageTestBase.flatMap { it.archiveFile }),
        files(r8LibNoDepsTestDeps),
        "generated-keep-rules-r8lib-exclude-deps.txt",
      )
    }

  fun CreateR8LibraryTask.assembleR8Lib(
    inputJarProvider: Provider<RegularFile>,
    generatedKeepRulesProvider: TaskProvider<SwissArmyKnifeTask>,
    classpath: FileCollection?,
  ) {
    inputJar = inputJarProvider
    if (classpath != null) {
      inputClasspath.from(classpath)
    }
    replaceInOutputJar = assistantJarConfig.flatMap { it.elements }.map { it.single().asFile }
    pgConfigs.from(
      File(rootDir, "src/main/keep.txt"),
      File(rootDir, "src/main/discard.txt"),
      generatedKeepRulesProvider,
      // TODO(b/294351878): Remove once enum issue is fixed
      File(rootDir, "src/main/keep_r8resourceshrinker.txt"),
    )
    pgConfigIncludes.from(File(rootDir, "src/main/dontwarn.txt"))
    enableKeepAnnotations = true
    enableHorizontalClassMerging = true
  }

  val assembleR8LibNoDepsLibrary =
    project.registerStampedR8Library(
      name = "assembleR8LibNoDeps",
      outputJar = File(rootDir, "build/libs/$r8LibNoDepsArtifactName"),
      r8compilerClasspath = r8WithRelocatedDepsConfig,
      excludingDepsVariant = true,
    ) {
      assembleR8Lib(
        inputJarProvider = swissArmyKnifeConfig.singleRegularFile(),
        generatedKeepRulesProvider = generateKeepRulesForR8LibNoDeps,
        classpath = files(mainDepsJarFilesConfig, mainProtoJarConfig),
      )
    }
  val assembleR8LibNoDeps = assembleR8LibNoDepsLibrary.task

  val assembleR8LibWithRelocatedDepsLibrary =
    project.registerStampedR8Library(
      name = "assembleR8LibWithRelocatedDeps",
      outputJar = File(rootDir, "build/libs/$r8LibArtifactName"),
      r8compilerClasspath = r8WithRelocatedDepsConfig,
    ) {
      assembleR8Lib(
        inputJarProvider = r8WithRelocatedDepsConfig.singleRegularFile(),
        generatedKeepRulesProvider = generateKeepRulesForR8LibWithRelocatedDeps,
        classpath = null,
      )
    }
  val assembleR8LibWithRelocatedDeps = assembleR8LibWithRelocatedDepsLibrary.task

  fun SwissArmyKnifeTask.rewriteTestsForR8Lib(
    r8LibJarMapProvider: Provider<RegularFile>,
    r8JarProvider: Provider<RegularFile>,
    testJarProvider: Provider<RegularFile>,
    testDeps: FileCollection,
    artifactName: String,
    addTestBaseClasspath: Boolean,
  ) {
    swissArmyKnifeClasspath.from(r8WithRelocatedDepsConfig)
    compiler = "r8"
    useLibJdk(Jdk.JDK_25)
    classpath.from(r8JarProvider, testDeps)
    if (addTestBaseClasspath) {
      classpath.from(packageTestBase)
    }
    pgRules = listOf("-keep class ** { *; }", "-dontshrink", "-dontoptimize", "-keepattributes *")
    applyMapping = r8LibJarMapProvider
    outputFile = File(rootDir, "build/libs/$artifactName")
    extraArgs = listOf("--classfile", "--debug")
    jar = testJarProvider
    obfuscateAllEnums = true
  }

  val rewriteTestsForR8LibWithRelocatedDeps =
    register<SwissArmyKnifeTask>("rewriteTestsForR8LibWithRelocatedDeps") {
      rewriteTestsForR8Lib(
        assembleR8LibWithRelocatedDepsLibrary.applyMappingFile,
        r8WithRelocatedDepsConfig.singleRegularFile(),
        relocateTestsForR8LibWithRelocatedDeps.flatMap { it.outputFile },
        files(r8LibTestDeps),
        "r8libtestdeps-cf.jar",
        true,
      )
    }

  val rewriteTestBaseForR8LibWithRelocatedDeps =
    register<SwissArmyKnifeTask>("rewriteTestBaseForR8LibWithRelocatedDeps") {
      rewriteTestsForR8Lib(
        assembleR8LibWithRelocatedDepsLibrary.applyMappingFile,
        r8WithRelocatedDepsConfig.singleRegularFile(),
        relocateTestBaseForR8LibWithRelocatedDeps.flatMap { it.outputFile },
        files(r8LibTestDeps),
        rewrittenTestBaseArtifactName,
        false,
      )
    }

  val rewriteTestsForR8LibNoDeps =
    register<SwissArmyKnifeTask>("rewriteTestsForR8LibNoDeps") {
      rewriteTestsForR8Lib(
        assembleR8LibNoDepsLibrary.applyMappingFile,
        swissArmyKnifeConfig.singleRegularFile(),
        packageTests.flatMap { it.archiveFile },
        files(r8LibNoDepsTestDeps),
        "r8lib-exclude-deps-testdeps-cf.jar",
        true,
      )
    }

  val rewriteTestBaseForR8LibNoDeps =
    register<SwissArmyKnifeTask>("rewriteTestBaseForR8LibNoDeps") {
      rewriteTestsForR8Lib(
        assembleR8LibNoDepsLibrary.applyMappingFile,
        swissArmyKnifeConfig.singleRegularFile(),
        packageTestBase.flatMap { it.archiveFile },
        files(r8LibNoDepsTestDeps),
        "r8lib-exclude-deps-testbase-cf.jar",
        false,
      )
    }

  val unzipTests =
    register<Sync>("unzipTests") {
      val injected = project.objects.newInstance<InjectedArcOps>()
      from(packageTests.map { injected.arcOps.zipTree(it.archiveFile) })
      into(layout.buildDirectory.dir("unpacked/test"))
    }

  val unzipTestBase =
    register<Sync>("unzipTestBase") {
      val injected = project.objects.newInstance<InjectedArcOps>()
      from(packageTestBase.map { injected.arcOps.zipTree(it.archiveFile) })
      into(layout.buildDirectory.dir("unpacked/testbase"))
    }

  fun Sync.unzipRewrittenTestsForR8Lib(
    rewrittenTestJarProvider: TaskProvider<SwissArmyKnifeTask>,
    outDirName: String,
  ) {
    val injected = project.objects.newInstance<InjectedArcOps>()
    from(rewrittenTestJarProvider.map { injected.arcOps.zipTree(it.outputFile) })
    into(layout.buildDirectory.dir("unpacked/$outDirName"))
  }

  val unzipRewrittenTestsForR8LibWithRelocatedDeps =
    register<Sync>("unzipRewrittenTestsForR8LibWithRelocatedDeps") {
      unzipRewrittenTestsForR8Lib(rewriteTestsForR8LibWithRelocatedDeps, "rewrittentests-r8lib")
    }

  val unzipRewrittenTestsForR8LibNoDeps =
    register<Sync>("unzipRewrittenTestsForR8LibNoDeps") {
      unzipRewrittenTestsForR8Lib(rewriteTestsForR8LibNoDeps, "rewrittentests-r8lib-exclude-deps")
    }

  fun Test.addAsInputAvailableViaSystemProperty(
    name: String,
    jarFile: Provider<RegularFile>,
    usePrebuiltLib: Boolean,
  ) {
    if (!usePrebuiltLib) {
      inputs.file(jarFile).withPropertyName(name).withNormalizer(ClasspathNormalizer::class.java)
    }
    jvmArgumentProviders.add(
      CommandLineArgumentProvider { listOf("-D$name=${jarFile.get().asFile.absolutePath}") }
    )
  }

  fun Test.setupR8LibTestEnvironment(
    testDeps: FileCollection,
    r8LibJar: Provider<RegularFile>,
    r8RuntimePath: FileCollection,
    unpackedTests: FileCollection,
    rewrittenTestBase: File,
    r8WithRelocatedDepsJar: File,
    r8LibPartitionMapFile: File?,
    testDataLocation: File,
    testBaseDataLocation: File,
    processKeepRulesJar: Provider<RegularFile>,
    swissArmyKnifeJar: Provider<RegularFile>,
    usePrebuiltLib: Boolean,
  ) {
    configure(
      isR8Lib = true,
      r8Jar = r8WithRelocatedDepsJar,
      r8LibPartitionMapFile = r8LibPartitionMapFile,
    )
    // R8lib should be used instead of the main output and all the tests in r8 should be mapped and
    // exists in r8LibTestPath.
    classpath = files(testDeps, r8LibJar, unpackedTests, rewrittenTestBase)
    testClassesDirs = unpackedTests
    systemProperty("TEST_DATA_LOCATION", testDataLocation.absolutePath)
    systemProperty("TESTBASE_DATA_LOCATION", testBaseDataLocation.absolutePath)
    systemProperty("R8_WITH_RELOCATED_DEPS", r8WithRelocatedDepsJar.absolutePath)
    addAsInputAvailableViaSystemProperty(
      "BUILD_PROP_PROCESS_KEEP_RULES_RUNTIME_PATH",
      processKeepRulesJar,
      usePrebuiltLib,
    )
    if (!usePrebuiltLib) {
      inputs
        .files(r8RuntimePath)
        .withPropertyName("BUILD_PROP_R8_RUNTIME_PATH")
        .withNormalizer(ClasspathNormalizer::class.java)
    }
    systemProperty("BUILD_PROP_R8_RUNTIME_PATH", r8RuntimePath.asPath)
    addAsInputAvailableViaSystemProperty("R8_SWISS_ARMY_KNIFE", swissArmyKnifeJar, usePrebuiltLib)
  }

  fun Test.testR8Lib(
    r8Lib: TaskProvider<StampR8LibraryTask>,
    unzipRewrittenTests: TaskProvider<Sync>,
    rewriteTestBase: TaskProvider<SwissArmyKnifeTask>,
  ) {
    logger.info("NOTE: Number of processors " + Runtime.getRuntime().availableProcessors())
    logger.info("NOTE: Max parallel forks " + maxParallelForks)
    val usePrebuiltLib = project.hasProperty("use_prebuilt_lib")
    val excludingDepsVariant = r8Lib.name == "assembleR8LibNoDeps"
    if (usePrebuiltLib) {
      val libsDir = getRoot().resolveAll("build", "libs")
      val r8LibJarFile = libsDir.resolve(r8LibArtifactName)
      val r8LibPartitionMapFile = libsDir.resolve(r8LibPartitionMapName)
      val r8WithRelocatedDepsJar = libsDir.resolve(r8WithRelocatedDepsArtifactName)
      val processKeepRulesJar = libsDir.resolve(processKeepRulesArtifactName)
      val r8AssistantJar = libsDir.resolve(r8AssistantLibArtifactName)
      val swissArmyKnifeJar = libsDir.resolve(swissArmyKnifeArtifactName)
      val keepAnnoToolsJar = prebuiltKeepAnnoToolsJar
      val keepAnnoAndroidXAnnotationsJar = prebuiltKeepAnnoAndroidXAnnotationsJar
      val undesugarerJar = prebuiltUndesugarerJar
      val rewrittenTestBaseJar = libsDir.resolve(rewrittenTestBaseArtifactName)
      val r8LibNoDepsJarFile = libsDir.resolve(r8LibNoDepsArtifactName)
      val unpackedTestsDir = layout.buildDirectory.dir("unpacked/rewrittentests-r8lib").get().asFile
      val unpackedTestDir = layout.buildDirectory.dir("unpacked/test").get().asFile
      val unpackedTestBaseDir = layout.buildDirectory.dir("unpacked/testbase").get().asFile

      doFirst {
        val requiredFiles =
          listOf(
            r8LibJarFile,
            r8LibNoDepsJarFile,
            keepAnnoToolsJar,
            keepAnnoAndroidXAnnotationsJar,
            undesugarerJar,
            rewrittenTestBaseJar,
            r8WithRelocatedDepsJar,
            processKeepRulesJar,
            r8AssistantJar,
            swissArmyKnifeJar,
          )
        for (file in requiredFiles) {
          if (!file.exists()) {
            throw GradleException(
              "Prebuilt artifact not found: ${file.absolutePath}. Ensure prepareTestArtifacts ran."
            )
          }
        }
        val requiredDirs = listOf(unpackedTestsDir, unpackedTestDir, unpackedTestBaseDir)
        for (dir in requiredDirs) {
          if (!dir.exists() || dir.listFiles().isNullOrEmpty()) {
            throw GradleException(
              "Prebuilt unpacked directory missing or empty: ${dir.absolutePath}."
            )
          }
        }
      }

      setupR8LibTestEnvironment(
        testDeps = prebuiltR8LibTestDeps,
        r8LibJar = layout.file(provider { r8LibJarFile }),
        r8RuntimePath = files(r8LibJarFile),
        unpackedTests = files(unpackedTestsDir),
        rewrittenTestBase = rewrittenTestBaseJar,
        r8WithRelocatedDepsJar = r8WithRelocatedDepsJar,
        r8LibPartitionMapFile = r8LibPartitionMapFile,
        testDataLocation = unpackedTestDir,
        testBaseDataLocation = unpackedTestBaseDir,
        processKeepRulesJar = layout.file(provider { processKeepRulesJar }),
        swissArmyKnifeJar = layout.file(provider { swissArmyKnifeJar }),
        usePrebuiltLib = usePrebuiltLib,
      )
    } else {
      dependsOn(
        r8Lib,
        r8WithRelocatedDepsConfig,
        assembleR8LibNoDeps,
        r8AssistantLibConfig,
        rewriteTestBase,
        unzipRewrittenTests,
        unzipTests,
        unzipTestBase,
      )
      if (excludingDepsVariant) {
        dependsOn(mainDepsJarFilesConfig, mainProtoJarConfig)
      }
      val r8LibJar = r8Lib.flatMap { it.outputJar }
      val r8LibPartitionMapFile = r8Lib.flatMap { it.outputPartitionMap }
      val r8WithRelocatedDepsJar = r8WithRelocatedDepsConfig.get().singleFile
      val r8RuntimePath =
        if (excludingDepsVariant) {
          files(r8LibJar, mainDepsJarFilesConfig, mainProtoJarConfig)
        } else {
          files(r8LibJar)
        }

      setupR8LibTestEnvironment(
        testDeps = files(if (excludingDepsVariant) r8LibNoDepsTestDeps else r8LibTestDeps),
        r8LibJar = r8LibJar,
        r8RuntimePath = r8RuntimePath,
        unpackedTests = unzipRewrittenTests.get().getOutputs().getFiles(),
        rewrittenTestBase = rewriteTestBase.getSingleOutputFile(),
        r8WithRelocatedDepsJar = r8WithRelocatedDepsJar,
        r8LibPartitionMapFile = r8LibPartitionMapFile.get().asFile,
        testDataLocation = unzipTests.getSingleOutputFile(),
        testBaseDataLocation = unzipTestBase.getSingleOutputFile(),
        processKeepRulesJar = processKeepRulesLibWithRelocatedDepsConfig.singleRegularFile(),
        swissArmyKnifeJar = swissArmyKnifeConfig.singleRegularFile(),
        usePrebuiltLib = usePrebuiltLib,
      )
    }

    systemProperty("R8_DEPS", mainDepsJarFilesConfig.get().asPath)
    systemProperty("com.android.tools.r8.artprofilerewritingcompletenesscheck", "true")

    javaLauncher = getJavaLauncher(Jdk.JDK_25)

    reports.junitXml.outputLocation.set(getRoot().resolveAll("build", "test-results", "test"))
    reports.html.outputLocation.set(getRoot().resolveAll("build", "reports", "tests", "test"))
  }

  val testR8LibWithRelocatedDeps =
    register<Test>("testR8LibWithRelocatedDeps") {
      testR8Lib(
        assembleR8LibWithRelocatedDeps,
        unzipRewrittenTestsForR8LibWithRelocatedDeps,
        rewriteTestBaseForR8LibWithRelocatedDeps,
      )
    }

  val testR8LibNoDeps =
    register<Test>("testR8LibNoDeps") {
      testR8Lib(
        assembleR8LibNoDeps,
        unzipRewrittenTestsForR8LibNoDeps,
        rewriteTestBaseForR8LibNoDeps,
      )
    }

  val packageStableDriver =
    register<Jar>("packageStableDriver") {
      val injected = project.objects.newInstance<InjectedArcOps>()
      from(packageTests.map { injected.arcOps.zipTree(it.archiveFile) }) {
        include("com/android/tools/r8/benchmarks/stable/StableBenchmarkDriver*.class")
      }
      destinationDirectory.set(getRoot().resolveAll("build", "libs"))
      archiveFileName.set("r8_stable_driver.jar")
    }

  // Prepares all build and test artifacts required to support use_prebuilt_lib.
  // Note: assembleR8LibNoDeps is required because tests like BootstrapCurrentEqualityTest and
  // SanityCheck verify compatibility between r8lib.jar and r8lib-exclude-deps.jar.
  val prepareTestArtifactsForR8LibWithRelocatedDeps =
    register("prepareTestArtifactsForR8LibWithRelocatedDeps") {
      dependsOn(
        assembleR8LibWithRelocatedDeps,
        assembleR8LibNoDeps,
        r8WithRelocatedDepsConfig,
        rewriteTestBaseForR8LibWithRelocatedDeps,
        unzipRewrittenTestsForR8LibWithRelocatedDeps,
        unzipTests,
        unzipTestBase,
        r8LibTestDeps,
        packageStableDriver,
        processKeepRulesLibWithRelocatedDepsConfig,
        r8AssistantLibConfig,
        swissArmyKnifeConfig,
      )
    }

  // Prepares all build and test artifacts required for running --no-r8lib tests.
  register("prepareTestArtifactsNoR8Lib") {
    dependsOn(
      ":tests_java_8:testClassesAll",
      ":tests_java_11:testClasses",
      ":tests_java_17:testClasses",
      ":tests_java_21:testClasses",
      ":tests_java_25:testClasses",
      ":tests_bootstrap:testClasses",
      r8WithRelocatedDepsConfig,
      swissArmyKnifeConfig,
      r8AssistantLibConfig,
      mainProtoJarConfig,
      mainDepsJarFilesConfig,
      testDepsJars,
    )
  }

  register<Jar>("packageSources") {
    from(zipTrees(internalSourcesConfig))
    archiveClassifier.set("sources")
    archiveFileName.set("r8-src.jar")
    destinationDirectory.set(getRoot().resolveAll("build", "libs"))
  }

  withType<Test> { extensions.configure<JacocoTaskExtension> { isEnabled = false } }

  named<JacocoReport>("jacocoTestReport") {
    executionData(
      objects.fileCollection().from(coverageExecConfig).asFileTree.matching { include("*.exec") }
    )
    sourceDirectories.setFrom(zipTrees(internalSourcesConfig))
    classDirectories.setFrom(
      objects.fileCollection().from(internalClassesConfig).asFileTree.matching {
        exclude("com/android/tools/r8/keepanno/proto/**")
      }
    )
    reports {
      xml.required.set(true)
      html.required.set(true)
    }
  }

  test {
    if (!project.hasProperty("use_prebuilt_lib")) {
      // Build processkeepruleslib.jar when running with --only_internal.
      if (project.hasProperty("only_internal")) {
        dependsOn(processKeepRulesLibWithRelocatedDepsConfig)
      }
    }
    if (project.hasProperty("r8lib")) {
      dependsOn(testR8LibWithRelocatedDeps)
    } else if (project.hasProperty("r8lib_no_deps")) {
      dependsOn(testR8LibNoDeps)
    } else {
      dependsOn(":tests_java_8:testAll")
      dependsOn(":tests_java_11:test")
      dependsOn(":tests_java_17:test")
      dependsOn(":tests_java_21:test")
      dependsOn(":tests_java_25:test")
      dependsOn(":tests_bootstrap:test")
    }
  }

  fun registerBenchmarkTasks(
    baseName: String,
    classpathProviders: List<Provider<RegularFile>>,
    prebuiltClasspath: Provider<List<File>> = provider {
      classpathProviders.map { it.get().asFile }
    },
    useCustomR8Jar: Boolean = false,
  ) {
    val useStableRunner = providers.gradleProperty("runner").orNull == "stable"
    register<RunBenchmarkTask>(baseName) {
      configureCommon(project)
      testDataLocation.set(layout.dir(unzipTests.map { it.destinationDir }))
      testBaseDataLocation.set(layout.dir(unzipTestBase.map { it.destinationDir }))
      if (useCustomR8Jar) {
        configureCustomR8Jar()
      }
      if (useStableRunner) {
        stableDriverJar.set(packageStableDriver.flatMap { it.archiveFile })
      }
      benchmarkClasspath.from(classpathProviders, r8LibTestDeps)
    }

    register<RunBenchmarkTask>("${baseName}Prebuilt") {
      configureCommon(project)
      testDataLocation.set(unzipTests.get().destinationDir)
      testBaseDataLocation.set(unzipTestBase.get().destinationDir)
      if (useCustomR8Jar) {
        configureCustomR8Jar()
      }
      if (useStableRunner) {
        stableDriverJar.set(packageStableDriver.get().archiveFile.get().asFile)
      }
      benchmarkClasspath.from(prebuiltClasspath.get(), prebuiltR8LibTestDeps)
    }
  }

  val r8LibBenchmarkClasspathProviders =
    listOf(
      assembleR8LibWithRelocatedDeps.flatMap { it.outputJar },
      rewriteTestsForR8LibWithRelocatedDeps.flatMap { it.outputFile },
      rewriteTestBaseForR8LibWithRelocatedDeps.flatMap { it.outputFile },
    )

  register<StageClasspathTask>("prepareStableBenchmark") {
    classpathFiles.from(r8LibBenchmarkClasspathProviders, r8LibTestDeps)
    outputDir.set(layout.buildDirectory.dir("stable-benchmark-classpath"))
  }

  registerBenchmarkTasks(
    baseName = "runBenchmark",
    classpathProviders = r8LibBenchmarkClasspathProviders,
  )

  registerBenchmarkTasks(
    baseName = "runBenchmarkNoLib",
    classpathProviders =
      listOf(
        r8WithRelocatedDepsConfig.singleRegularFile(),
        packageTests.flatMap { it.archiveFile },
        packageTestBase.flatMap { it.archiveFile },
      ),
    prebuiltClasspath =
      provider {
        listOf(
          r8WithRelocatedDepsConfig.get().singleFile,
          packageTests.get().archiveFile.get().asFile,
          packageTestBase.get().archiveFile.get().asFile,
        )
      },
  )

  registerBenchmarkTasks(
    baseName = "runBenchmarkWithCustomJar",
    classpathProviders =
      listOf(packageTests.flatMap { it.archiveFile }, packageTestBase.flatMap { it.archiveFile }),
    useCustomR8Jar = true,
  )
}

fun Task.getSingleOutputFile(): File = getOutputs().getSingleOutputFile()

fun TaskOutputs.getSingleOutputFile(): File = getFiles().getSingleFile()

fun TaskProvider<*>.getSingleOutputFile(): File = get().getSingleOutputFile()

abstract class StageClasspathTask : DefaultTask() {
  @get:Inject abstract val fsOps: FileSystemOperations

  @get:InputFiles
  @get:PathSensitive(PathSensitivity.NAME_ONLY)
  abstract val classpathFiles: ConfigurableFileCollection

  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun stage() {
    val names = classpathFiles.files.map { it.name }
    check(names.size == names.toSet().size) { "Duplicate jar names in staged classpath: $names" }
    val dest = outputDir.get().asFile
    fsOps.sync {
      from(classpathFiles)
      into(dest)
    }
    dest.resolve("classpath.txt").writeText(names.joinToString("\n", postfix = "\n"))
  }
}
