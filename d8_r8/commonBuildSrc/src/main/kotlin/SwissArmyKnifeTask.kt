// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService
import org.gradle.kotlin.dsl.getByName
import org.gradle.process.ExecOperations

@CacheableTask
public abstract class SwissArmyKnifeTask : DefaultTask() {
  @get:Inject public abstract val execOperations: ExecOperations

  @get:Classpath public abstract val swissArmyKnifeClasspath: ConfigurableFileCollection

  @get:Input public abstract val compiler: Property<String>

  @get:[Optional Classpath]
  public abstract val inputFiles: ConfigurableFileCollection

  @get:[Optional Classpath]
  public abstract val inputNoResFiles: ConfigurableFileCollection

  @get:[Optional Classpath]
  public abstract val libs: ConfigurableFileCollection

  @get:[Optional Input]
  public abstract val libJavaVersion: Property<Int>

  /** Represented by [libJavaVersion], we do not want to index the entire JDK directory. */
  @get:Internal public abstract val libJavaHome: DirectoryProperty

  public fun useLibJdk(jdk: Jdk) {
    libJavaVersion.set(jdk.version)
    libJavaHome.set(
      project.extensions
        .getByName<JavaToolchainService>("javaToolchains")
        .launcherFor { languageVersion.set(JavaLanguageVersion.of(jdk.version)) }
        .map { it.metadata.installationPath }
    )
  }

  @get:[Optional Classpath]
  public abstract val targets: ConfigurableFileCollection

  @get:[Optional Classpath]
  public abstract val sources: ConfigurableFileCollection

  @get:[Optional Classpath]
  public abstract val classpath: ConfigurableFileCollection

  @get:Input public abstract val pgRules: ListProperty<String>

  @get:[Optional InputFile PathSensitive(PathSensitivity.NONE)]
  public abstract val applyMapping: RegularFileProperty

  @get:[Optional Classpath]
  public abstract val jar: RegularFileProperty

  @get:Input
  public val obfuscateAllEnums: Property<Boolean> =
    project.objects.property(Boolean::class.java).convention(false)

  @get:OutputFile public abstract val outputFile: RegularFileProperty

  @get:Input public abstract val extraArgs: ListProperty<String>

  @TaskAction
  public fun relocate() {
    val rules = pgRules.get()
    validatePgRules(rules)
    val generatedPgConfLines = buildList {
      addAll(rules)
      if (applyMapping.isPresent) {
        add("-applymapping ${applyMapping.get().asFile.absolutePath}")
      }
    }
    val generatedPgConf =
      if (generatedPgConfLines.isNotEmpty()) {
        temporaryDir.resolve("generated-pg-conf.txt").apply {
          writeText(generatedPgConfLines.joinToString("\n", postfix = "\n"))
        }
      } else {
        null
      }
    execOperations.javaexec {
      classpath = swissArmyKnifeClasspath
      jvmArgs = listOf("-Xmx8g", "-ea")
      mainClass.set("com.android.tools.r8.SwissArmyKnife")
      if (obfuscateAllEnums.get()) {
        systemProperty("com.android.tools.r8.tracereferences.obfuscateAllEnums", true)
      }
      val myArgs = mutableListOf(compiler.get())
      myArgs.addAll(inputFiles.flatMap { listOf("--input", it.absolutePath) })
      myArgs.addAll(inputNoResFiles.flatMap { listOf("--input-no-res", it.absolutePath) })
      myArgs.addAll(libs.flatMap { listOf("--lib", it.absolutePath) })
      if (libJavaHome.isPresent) {
        check(libJavaVersion.isPresent) {
          "libJavaVersion must be set alongside libJavaHome for build cache correctness."
        }
        myArgs.addAll(listOf("--lib", libJavaHome.get().asFile.absolutePath))
      }
      myArgs.addAll(targets.flatMap { listOf("--target", it.absolutePath) })
      myArgs.addAll(sources.flatMap { listOf("--source", it.absolutePath) })
      myArgs.addAll(
        this@SwissArmyKnifeTask.classpath.flatMap { listOf("--classpath", it.absolutePath) }
      )
      if (generatedPgConf != null) {
        myArgs.addAll(listOf("--pg-conf", generatedPgConf.absolutePath))
      }
      myArgs.add("--output")
      myArgs.add(outputFile.get().asFile.absolutePath)
      myArgs.addAll(extraArgs.get())
      if (jar.isPresent) {
        myArgs.add(jar.get().asFile.absolutePath)
      }
      args = myArgs
    }
  }

  private fun validatePgRules(rules: List<String>) {
    for (rawRule in rules) {
      for (rawLine in rawRule.lineSequence()) {
        val line = rawLine.substringBefore('#').trim()
        check(!UNTRACKED_PG_DIRECTIVE.containsMatchIn(line)) {
          "Rejected '$line' in pgRules because it may reference an untracked file " +
            "(use a task input property such as SwissArmyKnifeTask.applyMapping instead). " +
            "Note: this guard is intentionally basic and fail-closed (for example, it rejects " +
            "all '@' characters, including annotations); extend it in SwissArmyKnifeTask if " +
            "a legitimate non-file rule is blocked."
        }
      }
    }
  }

  public companion object {
    private val UNTRACKED_PG_DIRECTIVE =
      Regex(
        "(?:^|[\\s}])-(" +
          "include|applymapping|injars|libraryjars|" +
          "obfuscationdictionary|classobfuscationdictionary|packageobfuscationdictionary" +
          ")|@"
      )
  }
}
