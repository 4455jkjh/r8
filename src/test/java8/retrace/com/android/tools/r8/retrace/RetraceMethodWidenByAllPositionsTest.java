// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.retrace;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
public class RetraceMethodWidenByAllPositionsTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public RetraceMethodWidenByAllPositionsTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  @Test
  public void testInlinedPositions() {
    String mapping =
        StringUtils.lines(
            "some.Main -> a:",
            "  1:1:void foo():10:10 -> a",
            "  1:1:void test():5 -> a",
            "  2:2:void bar():20:20 -> a",
            "  2:2:void foo():11 -> a",
            "  2:2:void test():5 -> a");
    RetraceFrameResult frameResult = widen(mapping, "a", "a");
    assertTrue(frameResult.isAmbiguous());
    assertFalse(frameResult.isEmpty());
    List<RetraceFrameElement> elements = frameResult.stream().collect(Collectors.toList());
    assertTrue(elements.stream().noneMatch(RetraceElement::isCompilerSynthesized));
    assertEquals(
        ImmutableList.of(
            ImmutableList.of(
                frame(method("some.Main", "foo", "()V"), 10),
                frame(method("some.Main", "test", "()V"), 5)),
            ImmutableList.of(
                frame(method("some.Main", "bar", "()V"), 20),
                frame(method("some.Main", "foo", "()V"), 11),
                frame(method("some.Main", "test", "()V"), 5))),
        collectFrameStacks(elements));
  }

  @Test
  public void testCrossClassInlining() {
    String mapping =
        StringUtils.lines(
            "some.Main -> a:",
            "  1:1:void other.Helper.help():30:30 -> a",
            "  1:1:void run():10 -> a",
            "  2:2:void run():11:11 -> a");
    RetraceFrameResult frameResult = widen(mapping, "a", "a");
    assertTrue(frameResult.isAmbiguous());
    assertFalse(frameResult.isEmpty());
    List<RetraceFrameElement> elements = frameResult.stream().collect(Collectors.toList());
    assertEquals(
        ImmutableList.of(
            ImmutableList.of(
                frame(method("other.Helper", "help", "()V"), 30),
                frame(method("some.Main", "run", "()V"), 10)),
            ImmutableList.of(frame(method("some.Main", "run", "()V"), 11))),
        collectFrameStacks(elements));
  }

  @Test
  public void testSinglePositionNoInlining() {
    String mapping = StringUtils.lines("some.Main -> a:", "  1:1:void single():10:10 -> a");
    RetraceFrameResult frameResult = widen(mapping, "a", "a");
    assertFalse(frameResult.isAmbiguous());
    assertFalse(frameResult.isEmpty());
    List<RetraceFrameElement> elements = frameResult.stream().collect(Collectors.toList());
    assertEquals(
        ImmutableList.of(ImmutableList.of(frame(method("some.Main", "single", "()V"), 10))),
        collectFrameStacks(elements));
  }

  @Test
  public void testOverloads() {
    String mapping =
        StringUtils.lines(
            "some.Main -> a:",
            "  1:1:void foo(int):10:10 -> a",
            "  2:2:void bar(java.lang.String):20:20 -> a");
    RetraceFrameResult frameResult = widen(mapping, "a", "a");
    assertTrue(frameResult.isAmbiguous());
    assertFalse(frameResult.isEmpty());
    List<RetraceFrameElement> elements = frameResult.stream().collect(Collectors.toList());
    assertEquals(
        ImmutableList.of(
            ImmutableList.of(frame(method("some.Main", "foo", "(I)V"), 10)),
            ImmutableList.of(frame(method("some.Main", "bar", "(Ljava/lang/String;)V"), 20))),
        collectFrameStacks(elements));
  }

  @Test
  public void testUnmappedMethod() {
    String mapping = StringUtils.lines("some.Main -> a:", "  1:1:void test():5:5 -> a");
    RetraceFrameResult frameResult = widen(mapping, "a", "missing");
    assertTrue(frameResult.isEmpty());
    assertFalse(frameResult.isAmbiguous());
    List<RetraceFrameElement> elements = frameResult.stream().collect(Collectors.toList());
    assertEquals(1, elements.size());
    RetracedMethodReference topFrame = elements.get(0).getTopFrame();
    assertTrue(topFrame.isUnknown());
    assertEquals("missing", topFrame.getMethodName());
  }

  private static RetraceFrameResult widen(
      String mapping, String obfuscatedClassName, String obfuscatedMethodName) {
    TestDiagnosticMessagesImpl diagnostics = new TestDiagnosticMessagesImpl();
    Retracer retracer =
        Retracer.createDefault(ProguardMapProducer.fromString(mapping), diagnostics);
    RetraceFrameResult result =
        retracer
            .retraceClass(Reference.classFromTypeName(obfuscatedClassName))
            .lookupMethod(obfuscatedMethodName)
            .widenByAllPositions();
    diagnostics.assertNoMessages();
    return result;
  }

  private static MethodReference method(String holder, String name, String descriptor) {
    return Reference.methodFromDescriptor(Reference.classFromTypeName(holder), name, descriptor);
  }

  private static String frame(MethodReference method, int position) {
    return method.toSourceString() + ":" + position;
  }

  private static List<List<String>> collectFrameStacks(List<RetraceFrameElement> elements) {
    return elements.stream()
        .map(
            element ->
                element.stream()
                    .map(
                        singleFrame -> {
                          RetracedMethodReference ref = singleFrame.getMethodReference();
                          return frame(
                              ref.asKnown().getMethodReference(),
                              ref.getOriginalPositionOrDefault(-1));
                        })
                    .collect(Collectors.toList()))
        .collect(Collectors.toList());
  }
}
