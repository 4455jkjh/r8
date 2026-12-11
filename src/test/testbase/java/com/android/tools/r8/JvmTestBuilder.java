// Copyright (c) 2018, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8;

import com.android.tools.r8.TestRuntime.CfRuntime;
import com.android.tools.r8.ToolHelper.ProcessResult;
import com.android.tools.r8.debug.CfDebugTestConfig;
import com.android.tools.r8.testing.AndroidBuildVersion;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.AndroidApp;
import com.android.tools.r8.utils.AndroidSdkIntFullEncoding;
import com.android.tools.r8.utils.UncheckedApiLevel;
import com.android.tools.r8.utils.internal.FileUtils;
import com.android.tools.r8.utils.internal.exceptions.Unimplemented;
import com.google.common.collect.ObjectArrays;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

public class JvmTestBuilder extends TestBuilder<JvmTestMultiRunResult, JvmTestBuilder> {

  // Ordered list of classpath entries.
  private List<Path> classpath = new ArrayList<>();
  private int testClasspathInsertIndex = -1;
  private List<String> vmArguments = new ArrayList<>();

  private AndroidApp.Builder builder = AndroidApp.builder();

  private JvmTestBuilder(TestState state) {
    super(state);
  }

  private Path writeClassesToJar(Collection<Class<?>> classes) {
    try {
      Path archive = getState().getNewTempFolder().resolve("out.jar");
      TestBase.writeClassesToJar(archive, classes);
      return archive;
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  public static JvmTestBuilder create(TestState state) {
    return new JvmTestBuilder(state);
  }

  @Override
  public boolean isJvmTestBuilder() {
    return true;
  }

  @Override
  JvmTestBuilder self() {
    return this;
  }

  @Override
  public JvmTestMultiRunResult run(TestRuntime runtime, String mainClass, String... args)
      throws IOException {
    assert runtime.isCf();
    AndroidApp app = builder.build();
    List<CfRuntime> cfRuntimes = runtime.asCfRuntimes();
    List<SingleTestRunResult> singleRunResults = new ArrayList<>(cfRuntimes.size());
    String[] arguments = ObjectArrays.concat(mainClass, args);
    List<Path> runClasspath = resolveClasspathForRun(mainClass);
    for (CfRuntime cfRuntime : cfRuntimes) {
      ProcessResult result = ToolHelper.runJava(cfRuntime, vmArguments, runClasspath, arguments);
      singleRunResults.add(new SingleTestRunResult(app, cfRuntime, result, getState()));
    }
    return new JvmTestMultiRunResult(app, getState(), singleRunResults);
  }

  private List<Path> resolveClasspathForRun(String mainClass) {
    if (testClasspathInsertIndex == -1) {
      return classpath;
    }
    Class<?> anchor;
    try {
      anchor = Class.forName(mainClass, false, JvmTestBuilder.class.getClassLoader());
    } catch (ClassNotFoundException e) {
      throw new RuntimeException(
          "Could not resolve test classpath anchor for main class " + mainClass, e);
    }
    List<Path> testClasspath = ToolHelper.getClassPathForTests(anchor);
    List<Path> resolved = new ArrayList<>(classpath.size() + testClasspath.size());
    resolved.addAll(classpath.subList(0, testClasspathInsertIndex));
    resolved.addAll(testClasspath);
    resolved.addAll(classpath.subList(testClasspathInsertIndex, classpath.size()));
    return resolved;
  }

  @Override
  public CfDebugTestConfig debugConfig(TestRuntime runtime) throws Exception {
    assert runtime.isCf();
    assert testClasspathInsertIndex == -1
        : "debugConfig() is not supported together with addTestClasspath()";
    return new CfDebugTestConfig(runtime.asCf(), classpath);
  }

  @Override
  public JvmTestBuilder addLibraryFiles(Collection<Path> files) {
    return addRunClasspathFiles(files);
  }

  @Override
  public JvmTestBuilder addLibraryClasses(Collection<Class<?>> classes) {
    return addRunClasspathFiles(writeClassesToJar(classes));
  }

  @Override
  public JvmTestBuilder addClasspathClasses(Collection<Class<?>> classes) {
    return addClasspath(writeClassesToJar(classes));
  }

  @Override
  public JvmTestBuilder addClasspathFiles(Collection<Path> files) {
    return addClasspath(files);
  }

  @Override
  public JvmTestBuilder addRunClasspathFiles(Collection<Path> files) {
    return addClasspath(files);
  }

  @Override
  public JvmTestBuilder addProgramClasses(Collection<Class<?>> classes) {
    return addProgramFiles(writeClassesToJar(classes));
  }

  @Override
  public JvmTestBuilder addProgramFiles(Collection<Path> files) {
    for (Path file : files) {
      if (FileUtils.isArchive(file)) {
        classpath.add(file);
        builder.addProgramFiles(file);
      } else if (FileUtils.isClassFile(file)) {
        try {
          addProgramClassFileData(Files.readAllBytes(file));
        } catch (IOException e) {
          throw new RuntimeException(e);
        }
      } else {
        assert Files.isDirectory(file);
        classpath.add(file);
      }
    }
    return self();
  }

  @Override
  public JvmTestBuilder addProgramClassFileData(Collection<byte[]> files) {
    try {
      Path out = getState().getNewTempFolder().resolve("out.jar");
      TestBase.writeClassFileDataToJar(out, files);
      addProgramFiles(out);
      return self();
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  @Override
  public JvmTestBuilder addProgramDexFileData(Collection<byte[]> data) {
    throw new Unimplemented("No support for adding dex file data directly");
  }

  public JvmTestBuilder addClasspath(Path... paths) {
    return addClasspath(Arrays.asList(paths));
  }

  public JvmTestBuilder addClasspath(Collection<Path> paths) {
    for (Path path : paths) {
      assert Files.isDirectory(path) || FileUtils.isArchive(path);
      classpath.add(path);
    }
    return self();
  }

  public JvmTestBuilder addTestClasspath() {
    if (testClasspathInsertIndex == -1) {
      testClasspathInsertIndex = classpath.size();
    }
    return self();
  }

  public JvmTestBuilder enablePreview() {
    addVmArguments("--enable-preview");
    return self();
  }

  public JvmTestBuilder configureJaCoCoAgentForOfflineInstrumentedCode(
      Path jacocoAgent, Path output) {
    addProgramFiles(jacocoAgent);
    addVmArguments(
        "-Djacoco-agent.destfile=" + output.toString(),
        "-Djacoco-agent.dumponexit=true",
        "-Djacoco-agent.output=file");
    return self();
  }

  public JvmTestBuilder enableJaCoCoAgent(Path jacocoAgent, Path output) {
    addProgramFiles(jacocoAgent);
    addVmArguments(
        String.format(
            "-javaagent:%s=destfile=%s,dumponexit=true,output=file", jacocoAgent, output));
    return self();
  }

  public JvmTestBuilder addVmArguments(Collection<String> arguments) {
    vmArguments.addAll(arguments);
    return self();
  }

  public JvmTestBuilder addVmArguments(String... arguments) {
    return addVmArguments(Arrays.asList(arguments));
  }

  public JvmTestBuilder disassemble() throws Exception {
    ToolHelper.disassemble(builder.build(), System.out);
    return self();
  }

  public JvmTestBuilder noVerify() {
    return addVmArguments("-noverify");
  }

  public JvmTestBuilder addAndroidBuildVersion() {
    return addAndroidBuildVersion(AndroidApiLevel.MAIN);
  }

  public JvmTestBuilder addAndroidBuildVersion(AndroidApiLevel apiLevel) {
    return addAndroidBuildVersion(apiLevel.asUnchecked());
  }

  public JvmTestBuilder addAndroidBuildVersion(UncheckedApiLevel apiLevel) {
    addVmArguments("-D" + AndroidBuildVersion.PROPERTY + "=" + apiLevel.getMajor());
    addVmArguments(
        "-D"
            + AndroidBuildVersion.VERSION_FULL_PROPERTY
            + "="
            + AndroidSdkIntFullEncoding.encode(apiLevel));
    return addProgramClasses(AndroidBuildVersion.class);
  }
}
