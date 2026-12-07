// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.mappingcompose;

import static com.android.tools.r8.mappingcompose.ComposeTestHelpers.doubleToSingleQuote;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.naming.ClassNameMapper;
import com.android.tools.r8.naming.ClassNamingForNameMapper.MappedRange;
import com.android.tools.r8.naming.MappingComposer;
import com.android.tools.r8.naming.mappinginformation.OutlineCallsiteMappingInformation;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.internal.StringUtils;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public final class ComposeMultipleOutlineCallsitesTest extends TestBase {

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withNoneRuntime().build();
  }

  public ComposeMultipleOutlineCallsitesTest(TestParameters parameters) {
    parameters.assertNoneRuntime();
  }

  private static final String MAPPING_MULTI_CALLERS_FOO =
      StringUtils.unixLines(
          "# {'id':'com.android.tools.r8.mapping','version':'2.2'}",
          "outline.Class -> a:",
          "    1:2:int outline():0:1 -> a",
          "    # {'id':'com.android.tools.r8.outline'}",
          "caller.First -> b:",
          "    1:1:void first():10:10 -> x",
          "    # {'id':'com.android.tools.r8.outlineCallsite',"
              + "'positions':{'1':2,'2':3},"
              + "'outline':'La;a()I'}",
          "    2:2:void first():20:20 -> x",
          "    3:3:void first():30:30 -> x",
          "caller.Second -> c:",
          "    1:1:void second():40:40 -> y",
          "    # {'id':'com.android.tools.r8.outlineCallsite',"
              + "'positions':{'1':2,'2':3},"
              + "'outline':'La;a()I'}",
          "    2:2:void second():50:50 -> y",
          "    3:3:void second():60:60 -> y");

  private static final String MAPPING_MULTI_CALLERS_BAR =
      StringUtils.unixLines(
          "# {'id':'com.android.tools.r8.mapping','version':'2.2'}",
          "a -> d:",
          "    10:11:int a():1:2 -> m",
          "b -> e:",
          "    1:1:void x():1:1 -> p",
          "c -> f:",
          "    1:1:void y():1:1 -> q");

  private static final String MAPPING_MULTI_CALLERS_EXPECTED =
      StringUtils.unixLines(
          "# {'id':'com.android.tools.r8.mapping','version':'2.2'}",
          "caller.First -> e:",
          "    1:1:void first():10:10 -> p",
          "    # {'id':'com.android.tools.r8.outlineCallsite',"
              + "'positions':{'10':2,'11':3},"
              + "'outline':'Ld;m()I'}",
          "    2:2:void first():20:20 -> p",
          "    3:3:void first():30:30 -> p",
          "caller.Second -> f:",
          "    1:1:void second():40:40 -> q",
          "    # {'id':'com.android.tools.r8.outlineCallsite',"
              + "'positions':{'10':2,'11':3},"
              + "'outline':'Ld;m()I'}",
          "    2:2:void second():50:50 -> q",
          "    3:3:void second():60:60 -> q",
          "outline.Class -> d:",
          "    10:11:int outline():0:1 -> m",
          "    # {'id':'com.android.tools.r8.outline'}");

  @Test
  public void compose_multipleCallsitesSameOutline_updatesAllCallsites() throws Exception {
    ClassNameMapper mappingForFoo = ClassNameMapper.mapperFromString(MAPPING_MULTI_CALLERS_FOO);
    ClassNameMapper mappingForBar = ClassNameMapper.mapperFromString(MAPPING_MULTI_CALLERS_BAR);

    String composed = MappingComposer.compose(mappingForFoo, mappingForBar);

    assertEquals(MAPPING_MULTI_CALLERS_EXPECTED, doubleToSingleQuote(composed));
  }

  @Test
  public void composeToClassNameMapper_multipleCallsitesSameOutlineInParallel_updatesAllCallsites()
      throws Exception {
    ClassNameMapper mappingForFoo = ClassNameMapper.mapperFromString(MAPPING_MULTI_CALLERS_FOO);
    ClassNameMapper mappingForBar = ClassNameMapper.mapperFromString(MAPPING_MULTI_CALLERS_BAR);
    ExecutorService executor = Executors.newFixedThreadPool(4);
    ClassNameMapper composedParallel;
    try {
      composedParallel =
          MappingComposer.composeToClassNameMapper(
              new InternalOptions(), executor, mappingForFoo, mappingForBar);
    } finally {
      executor.shutdown();
    }

    ClassNameMapper expected = ClassNameMapper.mapperFromString(MAPPING_MULTI_CALLERS_EXPECTED);
    assertEquals(expected.sorted().toString(), composedParallel.sorted().toString());
  }

  @Test
  public void compose_sharedOutlineCallsiteAcrossSplitRanges_doesNotDoublePatch() throws Exception {
    ClassNameMapper mappingForFoo =
        ClassNameMapper.mapperFromString(
            StringUtils.unixLines(
                "# {'id':'com.android.tools.r8.mapping','version':'2.2'}",
                "outline.Class -> a:",
                "    1:2:int outline():0:1 -> a",
                "    # {'id':'com.android.tools.r8.outline'}",
                "caller.Split -> b:",
                "    1:1:void foo():10:10 -> x",
                "    # {'id':'com.android.tools.r8.outlineCallsite',"
                    + "'positions':{'1':2,'2':3},"
                    + "'outline':'La;a()I'}",
                "    2:2:void foo():20:20 -> x",
                "    3:3:void foo():30:30 -> x",
                "    4:4:void foo():10:10 -> x"));
    // Share the exact same OutlineCallsiteMappingInformation instance across two MappedRanges so
    // both ranges register it during step 1 and exercise ReferenceOpenHashSet deduplication.
    List<MappedRange> splitRanges =
        mappingForFoo.getClassNaming("b").mappedRangesByRenamedName.get("x").getMappedRanges();
    OutlineCallsiteMappingInformation sharedCallsiteInfo =
        splitRanges.get(0).getOutlineCallsiteInformation().get(0);
    splitRanges
        .get(3)
        .addMappingInformation(
            sharedCallsiteInfo,
            prohibited -> fail("Unexpected prohibited addition: " + prohibited));
    ClassNameMapper mappingForBar =
        ClassNameMapper.mapperFromString(
            StringUtils.unixLines(
                "# {'id':'com.android.tools.r8.mapping','version':'2.2'}",
                "a -> d:",
                "    10:11:int a():1:2 -> m"));

    String composed = MappingComposer.compose(mappingForFoo, mappingForBar);

    String expected =
        StringUtils.unixLines(
            "# {'id':'com.android.tools.r8.mapping','version':'2.2'}",
            "caller.Split -> b:",
            "    1:1:void foo():10:10 -> x",
            "    # {'id':'com.android.tools.r8.outlineCallsite',"
                + "'positions':{'10':2,'11':3},"
                + "'outline':'Ld;m()I'}",
            "    2:2:void foo():20:20 -> x",
            "    3:3:void foo():30:30 -> x",
            "    4:4:void foo():10:10 -> x",
            "    # {'id':'com.android.tools.r8.outlineCallsite',"
                + "'positions':{'10':2,'11':3},"
                + "'outline':'Ld;m()I'}",
            "outline.Class -> d:",
            "    10:11:int outline():0:1 -> m",
            "    # {'id':'com.android.tools.r8.outline'}");
    assertEquals(expected, doubleToSingleQuote(composed));
  }
}
