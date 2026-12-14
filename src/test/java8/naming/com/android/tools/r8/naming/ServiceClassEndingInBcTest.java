// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.naming;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;

import com.android.tools.r8.DataEntryResource;
import com.android.tools.r8.R8TestCompileResultBase;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.utils.DataResourceConsumerForTesting;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.internal.Box;
import com.google.common.collect.ImmutableList;
import java.util.ServiceLoader;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

/**
 * Reproduction of a service class being obfuscated to a name ending in {@code .bc}, causing {@code
 * META-INF/services/<pkg>.bc} files to be treated as 32-bit RenderScript bitcode by aapt2 and
 * bundletool.
 */
@RunWith(Parameterized.class)
public class ServiceClassEndingInBcTest extends TestBase {

  private static final String REPACKAGED_PACKAGE = "repackaged.class.path";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void test() throws Exception {
    Box<DataResourceConsumerForTesting> dataResourceConsumer = new Box<>();
    R8TestCompileResultBase<?> compileResult =
        testForR8(parameters)
            .addProgramClasses(Main.class, Service.class, ServiceImpl.class)
            .addDataResources(
                DataEntryResource.fromString(
                    "META-INF/services/" + Service.class.getTypeName(),
                    Origin.unknown(),
                    ServiceImpl.class.getTypeName()))
            .addKeepMainRule(Main.class)
            .addKeepRules("-repackageclasses '" + REPACKAGED_PACKAGE + "'")
            .addClassObfuscationDictionary("bc")
            .addOptionsModification(
                options -> {
                  dataResourceConsumer.set(
                      new DataResourceConsumerForTesting(options.dataResourceConsumer));
                  options.dataResourceConsumer = dataResourceConsumer.get();
                })
            .compile()
            .inspect(
                inspector -> {
                  assertThat(inspector.clazz(Service.class), isAbsent());
                  ClassSubject serviceImpl = inspector.clazz(ServiceImpl.class);
                  assertThat(serviceImpl, isPresent());
                  // TODO(b/595319749): Service class should not be obfuscated to a name ending in
                  //  ".bc".
                  assertEquals(REPACKAGED_PACKAGE + ".bc", serviceImpl.getFinalName());
                });
    compileResult.run(parameters.getRuntime(), Main.class).assertSuccessWithOutputLines("Hello!");
    assertEquals(
        ImmutableList.of(REPACKAGED_PACKAGE + ".bc"),
        dataResourceConsumer.get().get("META-INF/services/" + REPACKAGED_PACKAGE + ".bc"));
  }

  public interface Service {

    String greet();
  }

  public static class ServiceImpl implements Service {

    @Override
    public String greet() {
      return "Hello!";
    }
  }

  public static class Main {

    public static void main(String[] args) {
      for (Service service : ServiceLoader.load(Service.class)) {
        System.out.println(service.greet());
      }
    }
  }
}
