// Copyright (c) 2023, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult
import org.gradle.internal.os.OperatingSystem
import org.gradle.testretry.TestRetryTaskExtension

public class TestConfigurationHelper {

  public companion object {

    private const val RESULT_SINK_BATCH_SIZE = 250
    private const val MAX_STACKTRACE_LINES = 100
    private const val TIMESTAMP_UPDATE_INTERVAL_MS = 10_000L

    private val gson = Gson()
    private val resultSinkBatch = mutableListOf<JsonObject>()

    private data class ResultSinkInfo(val address: String, val authToken: String)

    private val resultSinkInfo: ResultSinkInfo? by lazy {
      val luciContextPath = System.getenv("LUCI_CONTEXT") ?: return@lazy null
      try {
        val content = File(luciContextPath).readText()
        val json = gson.fromJson(content, JsonObject::class.java)
        val resultSink = json.getAsJsonObject("result_sink") ?: return@lazy null
        val address = resultSink.get("address")?.asString ?: return@lazy null
        val authToken = resultSink.get("auth_token")?.asString ?: return@lazy null
        ResultSinkInfo(address, authToken)
      } catch (e: Exception) {
        null
      }
    }

    private fun formatStackTrace(exception: Throwable, truncate: Boolean): String {
      val baos = ByteArrayOutputStream()
      exception.printStackTrace(PrintStream(baos, true, StandardCharsets.UTF_8))
      val stackTrace = baos.toString(StandardCharsets.UTF_8)
      return if (truncate) {
        stackTrace.lineSequence().take(MAX_STACKTRACE_LINES).joinToString("\n")
      } else {
        stackTrace
      }
    }

    private fun getStackTrace(
      exception: Throwable,
      rootDir: File,
      isR8Lib: Boolean,
      r8Jar: File?,
      r8LibPartitionMapFile: File?,
      printObfuscatedStacktraces: Boolean,
      truncate: Boolean,
    ): String {
      val stackTrace = formatStackTrace(exception, truncate)
      return if (isR8Lib) {
        retrace(rootDir, r8Jar!!, r8LibPartitionMapFile!!, stackTrace, printObfuscatedStacktraces)
      } else {
        stackTrace
      }
    }

    private fun retrace(
      rootDir: File,
      r8jar: File,
      partitionMapFile: File,
      stackTrace: String,
      printObfuscatedStacktraces: Boolean,
    ): String {
      val out = StringBuilder()
      val header = "RETRACED STACKTRACE: " + System.currentTimeMillis()
      out.append("\n--------------------------------------\n")
      out.append("${header}\n")
      out.append("--------------------------------------\n")
      val retracePath = rootDir.resolveAll("tools", "retrace.py")
      val python = if (OperatingSystem.current().isWindows) "python" else "python3"
      val command =
        mutableListOf(
          python,
          retracePath.toString(),
          "--quiet",
          "--partition-map",
          partitionMapFile.toString(),
          "--r8jar",
          r8jar.toString(),
        )
      val process = ProcessBuilder(command).start()
      process.outputStream.use { it.write(stackTrace.toByteArray(StandardCharsets.UTF_8)) }
      val processCompleted = process.waitFor(20L, TimeUnit.SECONDS) && process.exitValue() == 0
      out.append(process.inputStream.bufferedReader().use { it.readText() })
      if (!processCompleted) {
        out.append(command.joinToString(" ") + "\n")
        out.append("ERROR DURING RETRACING: " + System.currentTimeMillis() + "\n")
        out.append(process.errorStream.bufferedReader().use { it.readText() })
      }
      if (printObfuscatedStacktraces || !processCompleted) {
        out.append("\n\n--------------------------------------\n")
        out.append("OBFUSCATED STACKTRACE\n")
        out.append("--------------------------------------\n")
        out.append(stackTrace)
      }
      return out.toString()
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun reportToResultSink(
      test: Test,
      desc: TestDescriptor?,
      result: TestResult?,
      rootDir: File,
      isR8Lib: Boolean,
      r8Jar: File?,
      r8LibPartitionMapFile: File?,
      printObfuscatedStacktraces: Boolean,
      stackTraceForResultSink: String? = null,
    ) {
      val info = resultSinkInfo ?: return
      if (
        desc == null ||
          result == null ||
          desc.className == null ||
          result.resultType == TestResult.ResultType.SKIPPED
      ) {
        return
      }

      val displayName = desc.displayName
      val methodName = desc.name.substringBefore('[')
      val parameters =
        if (displayName.contains('[')) {
          displayName
            .substringAfter('[')
            .substringBeforeLast(']')
            // result_sink uses `:` to separate case name components.
            .replace(Regex(": ?"), "=")
            .split(", ")
        } else {
          emptyList()
        }

      val status =
        when (result.resultType) {
          TestResult.ResultType.SUCCESS -> "PASSED"
          TestResult.ResultType.FAILURE -> "FAILED"
          else -> "PRECLUDED"
        }
      val durationMs = result.endTime - result.startTime
      val duration = "${durationMs / 1000.0}s"

      val stackTraceStr: String? =
        if (result.resultType == TestResult.ResultType.FAILURE && result.exception != null) {
          stackTraceForResultSink
            ?: getStackTrace(
              result.exception as Throwable,
              rootDir,
              isR8Lib,
              r8Jar,
              r8LibPartitionMapFile,
              printObfuscatedStacktraces,
              truncate = true,
            )
        } else {
          null
        }

      val argumentString =
        if (displayName.contains('[')) {
          displayName.substringAfter('[').substringBeforeLast(']')
        } else {
          ""
        }
      val testIdStructuredObj =
        JsonObject().apply {
          addProperty("coarseName", desc.className?.substringBeforeLast(".") ?: "")
          addProperty("fineName", desc.className?.substringAfterLast(".") ?: "")
          add(
            "caseNameComponents",
            JsonArray().apply {
              add(methodName)
              parameters.forEach { add(it) }
            },
          )
        }

      val testResultObj =
        JsonObject().apply {
          addProperty("statusV2", status)
          addProperty("startTime", Instant.ofEpochMilli(result.startTime).toString())
          addProperty("duration", duration)
          add("testIdStructured", testIdStructuredObj)

          if (result.resultType == TestResult.ResultType.FAILURE) {
            add("failureReason", JsonObject().apply { addProperty("kind", "ORDINARY") })
          }

          val summaryHtml = "<p>Arguments string: $argumentString</p>"
          if (stackTraceStr != null) {
            val artifactContent =
              JsonObject().apply {
                addProperty("contents", Base64.encode(stackTraceStr.encodeToByteArray()))
              }
            add(
              "artifacts",
              JsonObject().apply { add("artifact-content-in-request", artifactContent) },
            )
            addProperty(
              "summaryHtml",
              summaryHtml +
                "<p>Stack trace:</p>" +
                "<p><text-artifact artifact-id=\"artifact-content-in-request\"></p>",
            )
          } else {
            addProperty("summaryHtml", summaryHtml)
          }
        }

      resultSinkBatch.add(testResultObj)
      if (
        resultSinkBatch.size >= RESULT_SINK_BATCH_SIZE ||
          result?.resultType == TestResult.ResultType.FAILURE
      ) {
        flushResultSink()
      }
    }

    private fun flushResultSink() {
      val info = resultSinkInfo ?: return
      if (resultSinkBatch.isEmpty()) {
        return
      }
      val batchToSend = resultSinkBatch.toList()
      resultSinkBatch.clear()
      sendResultSinkBatch(info, batchToSend)
    }

    private fun sendResultSinkBatch(info: ResultSinkInfo, batch: List<JsonObject>) {
      val payloadObj =
        JsonObject().apply { add("testResults", JsonArray().apply { batch.forEach { add(it) } }) }
      try {
        val url =
          URI("http://${info.address}/prpc/luci.resultsink.v1.Sink/ReportTestResults").toURL()
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = 10_000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "ResultSink ${info.authToken}")
        conn.outputStream.use {
          it.write(gson.toJson(payloadObj).toByteArray(StandardCharsets.UTF_8))
        }
        conn.inputStream.use { it.readBytes() }
      } catch (e: Exception) {
        // Ignore
      }
    }

    public fun setupTestTask(
      test: Test,
      isR8Lib: Boolean,
      r8Jar: File?,
      r8LibPartitionMapFile: File?,
    ) {
      // This should be redundant but is just here to be sure.
      test.outputs.doNotCacheIf("Test runs should not and cannot be cached") { true }
      // TODO(b/489058560) Enable when we have figured out re-running single test variants.
      // test.useJUnitPlatform()
      test.useJUnit()
      test.systemProperty("junit.jupiter.execution.parallel.enabled", "true")
      val project = test.project
      // Read testfilter at execution time so changing filters reuses the configuration cache.
      val testFilterProvider = project.providers.gradleProperty("testfilter")
      test.inputs.property("testfilter", testFilterProvider).optional(true)
      test.doFirst {
        val testFilter = testFilterProvider.orNull
        if (testFilter != null) {
          val testTask = this as Test
          testTask.filter.setFailOnNoMatchingTests(false)
          testFilter.split("|").forEach { testTask.filter.includeTestsMatching(it) }
        }
      }
      if (project.hasProperty("shard_count") && project.hasProperty("shard_number")) {
        val shardCount = project.property("shard_count").toString().toInt()
        val shardNumber = project.property("shard_number").toString().toInt()
        if (shardNumber < 0 || shardNumber >= shardCount) {
          throw org.gradle.api.GradleException(
            "Invalid shard_number $shardNumber for shard_count $shardCount. " +
              "shard_number must be non-negative and less than shard_count."
          )
        }
        println("NOTE: Running shard $shardNumber of $shardCount")
        test.exclude { element ->
          if (element.isDirectory) return@exclude false
          val path = element.path
          if (!path.endsWith(".class")) return@exclude false
          // We use the class name (path) to determine the shard.
          val baseName = path.substringBefore(".class")
          Math.floorMod(baseName.hashCode(), shardCount) != shardNumber
        }
      }
      if (project.hasProperty("kotlin_compiler_dev")) {
        test.systemProperty("com.android.tools.r8.kotlincompilerdev", "1")
      }

      if (project.hasProperty("kotlin_compiler_old")) {
        test.systemProperty("com.android.tools.r8.kotlincompilerold", "1")
      }

      if (project.hasProperty("generate_methods")) {
        test.systemProperty("com.android.tools.r8.generate_methods", "1")
      }

      if (project.hasProperty("dex_vm") && project.property("dex_vm") != "default") {
        project.logger.info("NOTE: Running with non default vm: " + project.property("dex_vm"))
        test.systemProperty("dex_vm", project.property("dex_vm")!!)
      }

      // Forward runtime configurations for test parameters.
      if (project.hasProperty("runtimes")) {
        project.logger.info("NOTE: Running with runtimes: " + project.property("runtimes"))
        test.systemProperty("runtimes", project.property("runtimes")!!)
      }

      if (project.hasProperty("art_profile_rewriting_completeness_check")) {
        test.systemProperty(
          "com.android.tools.r8.artprofilerewritingcompletenesscheck",
          project.property("art_profile_rewriting_completeness_check")!!,
        )
      }

      if (project.hasProperty("disable_assertions")) {
        test.enableAssertions = false
      }

      // Forward project properties into system properties.
      listOf(
          "local_development",
          "slow_tests",
          "desugar_jdk_json_dir",
          "desugar_jdk_libs",
          "test_dir",
          "command_cache_dir",
          "command_cache_stats_dir",
        )
        .forEach {
          val propertyName = it
          if (project.hasProperty(propertyName)) {
            project.property(propertyName)?.let { v -> test.systemProperty(propertyName, v) }
          }
        }

      if (project.hasProperty("only_internal")) {
        test.include("com/android/tools/r8/internal/**")
      }

      // Exclude sanity checks on lib jars when running without R8 lib,
      // since we don't build processkeepruleslib.jar with test.py --no-r8lib.
      if (!isR8Lib) {
        test.exclude("com/android/tools/r8/processkeeprules/sanitychecks/**")
      }

      if (project.hasProperty("no_arttests")) {
        test.exclude("com/android/tools/r8/art/**")
      }

      if (project.hasProperty("test_xmx")) {
        test.maxHeapSize = project.property("test_xmx")!!.toString()
      } else {
        test.maxHeapSize = "4G"
      }

      val printTimes = project.hasProperty("print_times")
      val oneLinePerTest = project.hasProperty("one_line_per_test")
      val hasUpdateTestTimestamp = project.hasProperty("update_test_timestamp")
      val rootDir = project.getRoot()
      val printObfuscatedStacktraces = project.hasProperty("print_obfuscated_stacktraces")
      val isCiServer =
        System.getenv().containsKey("SWARMING_BOT_ID") ||
          System.getenv().containsKey("KOKORO_BUILD_ID")

      if (isR8Lib || oneLinePerTest || hasUpdateTestTimestamp) {
        val updateTestTimestampPath =
          if (hasUpdateTestTimestamp) {
            project.property("update_test_timestamp")!!.toString()
          } else {
            null
          }
        test.addTestListener(
          object : TestListener {
            val testTimes = mutableMapOf<TestDescriptor?, Long>()
            val maxPrintTimesCount = 200
            var lastTimestampWrite = 0L

            override fun beforeSuite(desc: TestDescriptor?) {}

            override fun afterSuite(desc: TestDescriptor?, result: TestResult?) {
              if (printTimes) {
                // desc.parent == null when we are all done
                if (desc?.parent == null) {
                  testTimes
                    .toList()
                    .sortedByDescending { it.second }
                    .take(maxPrintTimesCount)
                    .forEach { println("${it.first} took: ${it.second}") }
                }
              }
              if (desc?.parent == null) {
                if (updateTestTimestampPath != null) {
                  File(updateTestTimestampPath).writeText(System.currentTimeMillis().toString())
                }
                flushResultSink()
                println(
                  "Test results: ${result?.successfulTestCount} passed, ${result?.failedTestCount} failed, ${result?.skippedTestCount} skipped"
                )
              }
            }

            override fun beforeTest(desc: TestDescriptor?) {
              if (oneLinePerTest) {
                println("Start executing ${desc}")
              }
              if (printTimes) {
                testTimes[desc] = Date().getTime()
              }
            }

            override fun afterTest(desc: TestDescriptor?, result: TestResult?) {
              if (oneLinePerTest) {
                println("Done executing ${desc} with result: ${result?.resultType}")
              }
              if (printTimes) {
                testTimes[desc] = Date().getTime() - testTimes[desc]!!
              }
              if (updateTestTimestampPath != null) {
                val now = System.currentTimeMillis()
                if (now - lastTimestampWrite >= TIMESTAMP_UPDATE_INTERVAL_MS) {
                  lastTimestampWrite = now
                  File(updateTestTimestampPath).writeText(now.toString())
                }
              }
              var stackTraceForResultSink: String? = null
              if (result?.resultType == TestResult.ResultType.FAILURE && result.exception != null) {
                val exception = result.exception as Throwable
                val stackTrace =
                  getStackTrace(
                    exception,
                    rootDir,
                    isR8Lib,
                    r8Jar,
                    r8LibPartitionMapFile,
                    printObfuscatedStacktraces,
                    truncate = isCiServer,
                  )
                println(stackTrace)
                if (isCiServer) {
                  stackTraceForResultSink = stackTrace
                }
              }
              reportToResultSink(
                test,
                desc,
                result,
                rootDir,
                isR8Lib,
                r8Jar,
                r8LibPartitionMapFile,
                printObfuscatedStacktraces,
                stackTraceForResultSink,
              )
            }
          }
        )
      } else {
        test.addTestListener(
          object : TestListener {

            override fun beforeSuite(desc: TestDescriptor?) {}

            override fun afterSuite(desc: TestDescriptor?, result: TestResult?) {
              if (desc?.parent == null) {
                flushResultSink()
                println(
                  "Test results: ${result?.successfulTestCount} passed, ${result?.failedTestCount} failed, ${result?.skippedTestCount} skipped"
                )
              }
            }

            override fun beforeTest(desc: TestDescriptor?) {}

            override fun afterTest(desc: TestDescriptor?, result: TestResult?) {
              var stackTraceForResultSink: String? = null
              if (result?.resultType == TestResult.ResultType.FAILURE && result.exception != null) {
                val exception = result.exception as Throwable
                val stackTrace = formatStackTrace(exception, truncate = isCiServer)
                println(stackTrace)
                if (isCiServer) {
                  stackTraceForResultSink = stackTrace
                }
              }
              reportToResultSink(
                test,
                desc,
                result,
                rootDir,
                isR8Lib,
                r8Jar,
                r8LibPartitionMapFile,
                printObfuscatedStacktraces,
                stackTraceForResultSink,
              )
            }
          }
        )
      }

      val userDefinedCoresPerFork = System.getenv("R8_GRADLE_CORES_PER_FORK")
      val processors = Runtime.getRuntime().availableProcessors()
      // See https://docs.gradle.org/current/dsl/org.gradle.api.tasks.testing.Test.html.
      if (!userDefinedCoresPerFork.isNullOrEmpty()) {
        test.maxParallelForks = maxOf(processors.div(userDefinedCoresPerFork.toInt()), 1)
      } else if (isCiServer || processors <= 48) {
        test.maxParallelForks = maxOf(processors.div(2), 1)
      } else {
        // On work machines this seems to give the best test execution time (without freezing).
        test.maxParallelForks = maxOf(processors.div(8), 1)
      }
      val activeProcessorsPerFork = maxOf(processors.div(test.maxParallelForks), 4)
      test.jvmArgs("-XX:ActiveProcessorCount=$activeProcessorsPerFork")

      val retry = test.extensions.getByType(TestRetryTaskExtension::class.java)
      if (isCiServer) {
        if (resultSinkInfo != null) {
          test.reports.html.required.set(false)
          test.reports.junitXml.required.set(false)
        }
        retry.maxRetries.set(1)
        // High maxFailures so parameterized tests aren't aborted from retries.
        retry.maxFailures.set(30)
      }
      retry.failOnPassedAfterRetry.set(false)
      retry.failOnSkippedAfterRetry.set(false)
    }
  }
}
