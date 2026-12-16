# R8 Build System

This document describes the high-level design, entry points, and cross-cutting
invariants of the R8 and D8 Gradle build. For module graphs, artifacts, and
plugin mechanics, read the respective build files.

## Design Principles

- **Hermetic:** The Python drivers ([`tools/gradle.py`](tools/gradle.py),
  [`tools/test.py`](tools/test.py)) download toolchains, Maven dependencies,
  and binary test assets from Google-hosted archives into `third_party/`. Then
  they start Gradle.
- **Bootstrapped and tested as shipped:** By default, `tools/test.py` and CI
  shrink R8 with R8 (`r8lib.jar` and `r8lib-exclude-deps.jar`) and rewrite test
  bytecode with `-applymapping`. For fast local iteration, pass `--no-r8lib` to
  skip shrinking and run directly against the compiled modules.
- **Build cache:** [`d8_r8/settingsBuildSrc`](d8_r8/settingsBuildSrc)
  configures a local build cache (`.buildcache`, shared across worktrees) and a
  remote GCP build cache (`r8-build-cache`) for the root build and
  `d8_r8/commonBuildSrc`.

## Entry Points

- **Module graph and top-level tasks:**
  [`settings.gradle.kts`](settings.gradle.kts),
  [`build.gradle.kts`](build.gradle.kts)
- **Build cache setup:** [`d8_r8/settingsBuildSrc`](d8_r8/settingsBuildSrc)
- **Convention plugins and custom tasks:**
  [`d8_r8/commonBuildSrc/build.gradle.kts`](d8_r8/commonBuildSrc/build.gradle.kts)
- **Internal and external dependency flavors (`*Internal`, `*External`,
  `R8Flavor`):**
  [`R8DependencyFlavorsPlugin.kt`](d8_r8/commonBuildSrc/src/main/kotlin/R8DependencyFlavorsPlugin.kt)
- **Packaging and release artifacts:**
  [`d8_r8/swissarmyknife/build.gradle.kts`](d8_r8/swissarmyknife/build.gradle.kts),
  [`d8_r8/dist/build.gradle.kts`](d8_r8/dist/build.gradle.kts),
  [`d8_r8/keepanno/build.gradle.kts`](d8_r8/keepanno/build.gradle.kts),
  [`d8_r8/keepanno_annotations/build.gradle.kts`](d8_r8/keepanno_annotations/build.gradle.kts),
  [`d8_r8/keepanno_annotations_androidx/build.gradle.kts`](d8_r8/keepanno_annotations_androidx/build.gradle.kts),
  [`d8_r8/library_desugar/build.gradle.kts`](d8_r8/library_desugar/build.gradle.kts)
- **Test orchestration, `r8lib` test rewrite, coverage, and benchmarks:**
  [`d8_r8/test/build.gradle.kts`](d8_r8/test/build.gradle.kts)
- **Maven dependencies and Gradle plugins:**
  [`gradle/libs.versions.toml`](gradle/libs.versions.toml)
- **Binary and test-data archives (GCS and X20), and test runtime data
  dependencies:**
  [`d8_r8/third_party/build.gradle.kts`](d8_r8/third_party/build.gradle.kts) and
  [`TestRuntimeDataDepPlugin.kt`](d8_r8/commonBuildSrc/src/main/kotlin/TestRuntimeDataDepPlugin.kt)
  (`com.android.tools.r8.TestDeps`)
- **Repository and build checks:**
  [`d8_r8/project_testing/build.gradle.kts`](d8_r8/project_testing/build.gradle.kts)
  (`:project_testing:check` checks docs and skills;
  `:project_testing:checkOutputs` runs all output tasks to verify none fail)
- **CI bot definitions (LUCI):**
  [`infra/config/global/main.star`](infra/config/global/main.star)

## Build Scripts

- **Update dependencies and toolchains:**
  - Local Maven repositories (`third_party/dependencies`,
    `third_party/dependencies_plugin`):
    [`tools/create_local_maven_with_dependencies.py`](tools/create_local_maven_with_dependencies.py)
    (`--studio <path>`)
  - Gradle, JDKs, Android SDKs, Chrome Headless, and X20 archives:
    [`tools/update_gradle.py`](tools/update_gradle.py),
    [`tools/update_openjdk.py`](tools/update_openjdk.py),
    [`tools/add-android-sdk.py`](tools/add-android-sdk.py),
    [`tools/update_chrome_headless.py`](tools/update_chrome_headless.py),
    [`tools/upload_to_x20.py`](tools/upload_to_x20.py)
- **Archive and release drivers (consumers of the Gradle dist tasks):**
  [`tools/archive.py`](tools/archive.py),
  [`tools/archive_desugar_jdk_libs.py`](tools/archive_desugar_jdk_libs.py),
  [`tools/archive_r8_assistant.py`](tools/archive_r8_assistant.py),
  [`tools/create_maven_release.py`](tools/create_maven_release.py)
- **Gradle build benchmarks:**
  [`tools/gradle_benchmark.py`](tools/gradle_benchmark.py) and
  [`tools/gradle_benchmark.scenarios`](tools/gradle_benchmark.scenarios)

## Cross-Cutting Invariants

Gradle does not enforce these invariants automatically, or a violation fails
silently:

- **Project Isolation:** Do not add new cross-project
  `project(":other").tasks.*` lookups, `subprojects {}` blocks, or
  `allprojects {}` blocks. To share outputs, use consumable configurations.
- **Remote build cache and `@CacheableTask` correctness:**
  - Always declare `@PathSensitive(NONE|RELATIVE)` or `@Classpath` explicitly.
    Do not use the default (`ABSOLUTE`).
  - Do not write absolute paths into generated inputs.
  - Track or reject indirect file reads (for example ProGuard `-include`,
    `-applymapping`, and `@`).
  - Keep collection inputs deterministic.
  - Identify JDK libraries by version (`useLibJdk`).
- **Configuration cache reuse:** `problems=fail` catches illegal captures. Do
  not read volatile inputs (`git`, test filters) at configuration time, because
  these reads silently invalidate the cache entry between runs.
- **Keep `--no-r8lib` tests fast:** Do not make `--no-r8lib` test tasks depend
  on shrunk or dist artifacts (for example `r8.jar` or `r8AssistantLib`). Keep
  external test dependencies as raw jars. Do not repack large archives (for
  example Playwright) into fat jars, because JUnit discovery scans them.
