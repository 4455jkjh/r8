// Copyright (c) 2019, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.regress;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper;
import com.android.tools.r8.utils.ZipUtils;
import com.android.tools.r8.utils.internal.StringUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

class Tester {
  public int foo() {
    float[][][] fs = new float[1][2][3];
    return fs.length;
  }

  public static void main(String[] args) {
    System.out.println(new Tester().foo());
  }
}

// The DirectoryClasspathProvider asserts lookups are reference types which witnessed the issue.
@RunWith(Parameterized.class)
public class RegressionForPrimitiveDefinitionForLookup extends TestBase {

  public final Class<Tester> CLASS = Tester.class;
  public String EXPECTED = StringUtils.lines("1");

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withDexRuntimes().build();
  }

  @Test
  public void testWithArchiveClasspath() throws Exception {
    testForD8()
        .addClasspathClasses(CLASS)
        .addProgramClasses(CLASS)
        .run(parameters.getRuntime(), CLASS)
        .assertSuccessWithOutput(EXPECTED);
  }

  @Test
  public void testWithDirectoryClasspath() throws Exception {
    Path dir = temp.newFolder().toPath();
    Path target = dir.resolve(ZipUtils.zipEntryNameForClass(CLASS));
    Files.createDirectories(target.getParent());
    Files.copy(ToolHelper.getClassFileForTestClass(CLASS), target);
    testForD8()
        .addClasspathFiles(dir)
        .addProgramClasses(CLASS)
        .run(parameters.getRuntime(), CLASS)
        .assertSuccessWithOutput(EXPECTED);
  }
}
