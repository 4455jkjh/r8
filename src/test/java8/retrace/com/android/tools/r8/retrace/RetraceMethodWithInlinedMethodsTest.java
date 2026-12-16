// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.retrace;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestDiagnosticMessagesImpl;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.references.MethodReference;
import com.android.tools.r8.references.Reference;
import com.android.tools.r8.utils.internal.StringUtils;
import com.google.common.collect.ImmutableList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class RetraceMethodWithInlinedMethodsTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public RetraceMethodWithInlinedMethodsTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Test
  public void testInlinedMethods() {
    String mapping =
        StringUtils.lines(
            "some.Main -> a:",
            "  1:1:void foo():10:10 -> a",
            "  1:1:void test():5 -> a",
            "  2:2:void bar():20:20 -> a",
            "  2:2:void foo():11 -> a",
            "  2:2:void test():5 -> a");
    RetraceMethodResult baseResult = lookup(mapping, "a", "a");
    assertFalse(baseResult.isAmbiguous());
    assertEquals(ImmutableList.of(method("some.Main", "test", "()V")), collectMethods(baseResult));

    RetraceMethodResult withInlined = baseResult.withInlinedMethods();
    assertTrue(withInlined.isAmbiguous());
    assertFalse(withInlined.isEmpty());
    assertSame(withInlined, withInlined.withInlinedMethods());
    List<RetraceMethodElement> elements = withInlined.stream().collect(Collectors.toList());
    assertTrue(elements.stream().noneMatch(RetraceElement::isCompilerSynthesized));
    assertEquals(
        ImmutableList.of(
            method("some.Main", "test", "()V"),
            method("some.Main", "foo", "()V"),
            method("some.Main", "bar", "()V")),
        collectMethods(elements));
  }

  @Test
  public void testCrossClassInlining() {
    String mapping =
        StringUtils.lines(
            "some.Main -> a:",
            "  1:1:void other.Helper.help():30:30 -> a",
            "  1:1:void run():10 -> a",
            "  2:2:void run():11:11 -> a");
    RetraceMethodResult withInlined = lookup(mapping, "a", "a").withInlinedMethods();
    assertTrue(withInlined.isAmbiguous());
    assertFalse(withInlined.isEmpty());
    assertEquals(
        ImmutableList.of(method("some.Main", "run", "()V"), method("other.Helper", "help", "()V")),
        collectMethods(withInlined));
  }

  @Test
  public void testNoInlining() {
    String mapping =
        StringUtils.lines(
            "some.Main -> a:", "  1:1:void single():10:10 -> a", "  2:2:void single():20:20 -> a");
    RetraceMethodResult withInlined = lookup(mapping, "a", "a").withInlinedMethods();
    assertFalse(withInlined.isAmbiguous());
    assertFalse(withInlined.isEmpty());
    assertEquals(
        ImmutableList.of(method("some.Main", "single", "()V")), collectMethods(withInlined));
  }

  @Test
  public void testCompilerSynthesizedOutermostWithNonSyntheticInlinee() {
    String mapping =
        StringUtils.lines(
            "# {\"id\":\"com.android.tools.r8.mapping\",\"version\":\"1.0\"}",
            "some.Main -> a:",
            "  1:1:void foo():10:10 -> a",
            "  1:1:void synth():0 -> a",
            "  # {\"id\":\"com.android.tools.r8.synthesized\"}");
    RetraceMethodResult withInlined = lookup(mapping, "a", "a").withInlinedMethods();
    assertTrue(withInlined.isAmbiguous());
    List<RetraceMethodElement> elements = withInlined.stream().collect(Collectors.toList());
    assertEquals(2, elements.size());
    assertEquals(
        method("some.Main", "synth", "()V"),
        elements.get(0).getRetracedMethod().asKnown().getMethodReference());
    assertTrue(elements.get(0).isCompilerSynthesized());
    assertEquals(
        method("some.Main", "foo", "()V"),
        elements.get(1).getRetracedMethod().asKnown().getMethodReference());
    assertFalse(elements.get(1).isCompilerSynthesized());
  }

  @Test
  public void testUnmappedMethod() {
    String mapping = StringUtils.lines("some.Main -> a:", "  1:1:void test():5:5 -> a");
    RetraceMethodResult withInlined = lookup(mapping, "a", "missing").withInlinedMethods();
    assertTrue(withInlined.isEmpty());
    assertFalse(withInlined.isAmbiguous());
    List<RetraceMethodElement> elements = withInlined.stream().collect(Collectors.toList());
    assertEquals(1, elements.size());
    assertTrue(elements.get(0).isUnknown());
    assertEquals("missing", elements.get(0).getRetracedMethod().getMethodName());
  }

  private static RetraceMethodResult lookup(
      String mapping, String obfuscatedClassName, String obfuscatedMethodName) {
    TestDiagnosticMessagesImpl diagnostics = new TestDiagnosticMessagesImpl();
    Retracer retracer =
        Retracer.createDefault(ProguardMapProducer.fromString(mapping), diagnostics);
    RetraceMethodResult result =
        retracer
            .retraceClass(Reference.classFromTypeName(obfuscatedClassName))
            .lookupMethod(obfuscatedMethodName);
    diagnostics.assertNoMessages();
    return result;
  }

  private static MethodReference method(String holder, String name, String descriptor) {
    return Reference.methodFromDescriptor(Reference.classFromTypeName(holder), name, descriptor);
  }

  private static List<MethodReference> collectMethods(RetraceMethodResult result) {
    return collectMethods(result.stream().collect(Collectors.toList()));
  }

  private static List<MethodReference> collectMethods(List<RetraceMethodElement> elements) {
    return elements.stream()
        .map(element -> element.getRetracedMethod().asKnown().getMethodReference())
        .collect(Collectors.toList());
  }
}
