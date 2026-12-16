# Gemini Code Exploration Guide: R8 Project

## Project Overview

This project contains the source code for D8 and R8, two critical tools for Android development.

*   **D8:** A dexer that converts Java bytecode to DEX format.
*   **R8:** A shrinker and minifier that optimizes Java bytecode and converts it to DEX format.

The Git project is written in Java and Kotlin and uses Gradle. See [BUILD.md](BUILD.md) for details on the build.

## Building and Running

### Building

The primary build script is `tools/gradle.py`. To build the project, run:

```bash
tools/gradle.py -q r8
```

This will produce a JAR file at `build/libs/r8.jar`.

For a lighter target that just compiles the production code without building the full R8 JAR or test modules, you can use:

```bash
tools/gradle.py -q classes
```

To compile both production code and test modules (without running the tests), use:

```bash
tools/gradle.py -q testClasses
```

Only run without `-q` if more information is needed about the build details.

### Disabling Error Prone

Compilation is usually pretty strict due to Error Prone. You can turn it off for debugging-style edits (e.g., leaving unused imports) by passing the property `-Pdisable_errorprone`:

```bash
tools/gradle.py -q classes -Pdisable_errorprone
```

### Running D8

D8 is used to convert Java class files to the DEX format.

**Debug build:**

```bash
java -cp build/libs/r8.jar com.android.tools.r8.D8 \
       --min-api <min-api> \
       --output out.zip \
       --lib <android.jar> \
       input.jar
```

**Release build:**

```bash
java -cp build/libs/r8.jar com.android.tools.r8.D8 \
       --release \
       --min-api <min-api> \
       --output out.zip \
       --lib <android.jar> \
       input.jar
```

### Running R8

R8 is used to shrink, optimize and minify Java class files.

```bash
java -cp build/libs/r8.jar com.android.tools.r8.R8 \
       --release \
       --min-api <min-api> \
       --output out.zip \
       --pg-conf proguard-rules.pro \
       --lib <android.jar> \
       input.jar
```

### Testing

Tests are run using the `tools/test.py` script:

```bash
tools/test.py -q --no-internal
```

> [!NOTE]
> `test.py` invokes Gradle, so avoid running concurrent invocations of it to prevent conflicts.

By default, this runs tests using r8lib.jar, which is a bootstrapped R8. It is possible to speed up local testing by running tests with a non-bootstrapped R8:

```bash
tools/test.py -q --no-internal --no-r8lib
```

It is possible to run a single test by passing the name of the test, e.g.,

```bash
tools/test.py -q --no-internal --no-r8lib *ProguardConfigurationParserTest*
```

`tools/test.py` can take multiple additive filters.

```bash
tools/test.py -q --no-internal --no-r8lib *ProguardConfigurationParserTest* *ClassInlinerTest*
```

When using `--no-r8lib`, you can pass `--test-module` (repeatable) to run only specific Gradle test module(s) under `d8_r8/test_modules/` (see `includeTestProject` in `settings.gradle.kts`) instead of all test modules. Note that `tests_java_8` only covers `src/test/java/`; tests under `src/test/java8/<submodule>/` live in nested modules named `tests_java_8:<submodule>` (e.g., `tests_java_8:shaking`, `tests_java_8:apimodel`, `tests_java_8:ir`):

```bash
tools/test.py -q --no-internal --no-r8lib --test-module tests_java_8:shaking *ProguardConfigurationParserTest*
```

Only run without `-q` if more information is needed about the build details.

### Updating code for tests extending `com.android.tools.r8.cfmethodgeneration.CodeGenerationBase`

Subclasses of `com.android.tools.r8.cfmethodgeneration.CodeGenerationBase` have tests to check that code templates have been generated. E.g.
`com.android.tools.r8.ir.desugar.backports.GenerateBackportMethods` has the test `testBackportsGenerated()`. When these test fails due to
changes requiring regenerating code the option `--generate-methods` can be passed to `tools/test.py` when running the test to generate the
code instead of just checking what was previously generated.


### Testing with Kotlin developer compiler versions

To run tests with the latest Kotlin developer version first download it by running

```bash
tools/download_kotlin.py --version dev
```

To run tests with this downloaded compiler pass `--kotlin-compiler-dev` to
`tools/test.py` (or alternatively set `withDevCompiler` to `true` in the class
`com.android.tools.r8.KotlinTestParameters.Builder` either using the system property
`com.android.tools.r8.kotlincompilerdev` or by temporarily editing the file).

## Development Conventions

### Presubmit

Format the modified files with this command:

```bash
tools/fmt_diff.py
```

Run the presubmit checks ([`PRESUBMIT.py`](PRESUBMIT.py)) locally with this command:

```bash
tools/run_presubmit.py
```

### Copyright Headers

All new files must contain a copyright header. The format is checked by the presubmit script.

### Testing

There are several conventions for writing tests, including:

*   Do not add `.disassemble()` to tests.
*   Do not add `.allowStdoutMessages()` or `.allowStderrMessages()` to tests.

### Contributions

Contributions to the project require signing a Contributor License Agreement (CLA). See `CONTRIBUTING.md` for more details.
