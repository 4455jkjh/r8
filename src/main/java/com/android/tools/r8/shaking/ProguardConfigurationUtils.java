// Copyright (c) 2017, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.shaking;

import com.android.tools.r8.dex.Constants;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.ClassAccessFlags;
import com.android.tools.r8.graph.DexClass;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.graph.FieldAccessFlags;
import com.android.tools.r8.origin.Origin;
import com.android.tools.r8.shaking.ProguardConfigurationParser.IdentifierPatternWithWildcardsAndNegation;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.InternalOptions;
import com.android.tools.r8.utils.internal.LongInterval;
import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.objects.Reference2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class ProguardConfigurationUtils {

  private static final ClassAccessFlags BUILD_VERSION_CLASS_ACCESS_FLAGS =
      ClassAccessFlags.fromSharedAccessFlags(Constants.ACC_PUBLIC);
  private static final FieldAccessFlags BUILD_VERSION_FIELD_ACCESS_FLAGS =
      FieldAccessFlags.fromSharedAccessFlags(
          Constants.ACC_PUBLIC | Constants.ACC_STATIC | Constants.ACC_FINAL);

  public static List<ProguardConfigurationRule> synthesizeRules(AppView<?> appView) {
    List<ProguardConfigurationRule> synthesizedRules = new ArrayList<>();
    DexItemFactory factory = appView.dexItemFactory();
    InternalOptions options = appView.options();
    // Add synthesized -assumenosideeffects from min api if relevant.
    Reference2IntMap<DexField> minApiFields = new Reference2IntLinkedOpenHashMap<>();
    options.forEachSynthesizedMinApiField(
        (field, minValue) -> {
          assert field.getHolderType().isIdenticalTo(factory.androidOsBuildVersionType);
          minApiFields.put(field, minValue);
        });
    if (!minApiFields.isEmpty()) {
      removeFieldsWithExplicitAssumeRules(
          factory, options.getProguardConfiguration().getRules(), minApiFields.keySet());
      if (!minApiFields.isEmpty()) {
        ImmutableList.Builder<ProguardMemberRule> memberRulesBuilder = ImmutableList.builder();
        for (Reference2IntMap.Entry<DexField> entry : minApiFields.reference2IntEntrySet()) {
          memberRulesBuilder.add(
              buildAssumeNoSideEffectsMemberRuleForField(entry.getKey(), entry.getIntValue()));
        }
        synthesizedRules.add(
            buildAssumeNoSideEffectsRuleForApiLevel(
                factory, options.getMinApiLevel(), memberRulesBuilder.build()));
      }
    }
    // Add synthesized -keepclassmembers rules for the default initializer of classes that inherit
    // from android.app.Fragment and android.app.ZygotePreload. This is needed since the Android
    // Platform may reflectively access these instance initializers.
    DexClass androidAppFragment =
        appView.appInfo().definitionForWithoutExistenceAssert(factory.androidAppFragment);
    if (androidAppFragment != null) {
      synthesizedRules.add(
          buildKeepClassMembersNoShrinkingOfInitializerOnSubclasses(factory, androidAppFragment));
    }
    DexClass androidAppZygotePreload =
        appView.appInfo().definitionForWithoutExistenceAssert(factory.androidAppZygotePreload);
    if (androidAppZygotePreload != null) {
      synthesizedRules.add(
          buildKeepClassMembersNoShrinkingOfInitializerOnSubclasses(
              factory, androidAppZygotePreload));
    }
    return synthesizedRules;
  }

  private static ProguardAssumeNoSideEffectRule buildAssumeNoSideEffectsRuleForApiLevel(
      DexItemFactory factory, AndroidApiLevel apiLevel, List<ProguardMemberRule> memberRules) {
    Origin synthesizedFromApiLevel =
        new Origin(Origin.root()) {
          @Override
          public String part() {
            return "<SYNTHESIZED_FROM_API_LEVEL_" + apiLevel.getNumericString() + ">";
          }
        };

    return ProguardAssumeNoSideEffectRule.builder()
        .setOrigin(synthesizedFromApiLevel)
        .setClassType(ProguardClassType.CLASS)
        .setClassNames(
            ProguardClassNameList.singletonList(
                ProguardTypeMatcher.create(factory.androidOsBuildVersionType)))
        .setMemberRules(memberRules)
        .build();
  }

  private static ProguardMemberRule buildAssumeNoSideEffectsMemberRuleForField(
      DexField field, int minValue) {
    ProguardAccessFlags publicStaticFinalFlags = new ProguardAccessFlags();
    publicStaticFinalFlags.setPublic();
    publicStaticFinalFlags.setStatic();
    publicStaticFinalFlags.setFinal();

    return ProguardMemberRule.builder()
        .setAccessFlags(publicStaticFinalFlags)
        .setRuleType(ProguardMemberType.FIELD)
        .setTypeMatcher(ProguardTypeMatcher.create(field.getType()))
        .setName(new IdentifierPatternWithWildcardsAndNegation(field.getName().toString()))
        .setReturnValue(new ProguardMemberRuleValue(new LongInterval(minValue, Integer.MAX_VALUE)))
        .build();
  }

  /**
   * Remove from {@code fields} any public static final field on android.os.Build$VERSION matched by
   * an explicit -assumevalues or -assumenosideeffects rule.
   */
  private static void removeFieldsWithExplicitAssumeRules(
      DexItemFactory factory, List<ProguardConfigurationRule> rules, Set<DexField> fields) {
    assert !fields.isEmpty();
    for (ProguardConfigurationRule rule : rules) {
      if (!(rule instanceof ProguardAssumeValuesRule
          || rule instanceof ProguardAssumeNoSideEffectRule)) {
        continue;
      }
      if ((rule.getClassType() == ProguardClassType.CLASS) == rule.getClassTypeNegated()) {
        continue;
      }
      if (!rule.getClassAccessFlags().containsAll(BUILD_VERSION_CLASS_ACCESS_FLAGS)
          || !rule.getNegatedClassAccessFlags().containsNone(BUILD_VERSION_CLASS_ACCESS_FLAGS)) {
        continue;
      }
      if (!rule.getClassAnnotations().isEmpty() || !rule.getInheritanceAnnotations().isEmpty()) {
        continue;
      }
      if (rule.hasInheritanceClassName()
          && !rule.getInheritanceClassName().matches(factory.objectType)) {
        continue;
      }
      if (rule.getClassNames().hasWildcards()
          || !rule.getClassNames().matches(factory.androidOsBuildVersionType)) {
        continue;
      }
      for (ProguardMemberRule memberRule : rule.getMemberRules()) {
        if (!memberRule.getAnnotations().isEmpty()
            || !memberRule.getAccessFlags().containsAll(BUILD_VERSION_FIELD_ACCESS_FLAGS)
            || !memberRule.getNegatedAccessFlags().containsNone(BUILD_VERSION_FIELD_ACCESS_FLAGS)) {
          continue;
        }
        switch (memberRule.getRuleType()) {
          case ALL:
          case ALL_FIELDS:
            fields.clear();
            return;
          case FIELD:
            fields.removeIf(
                field ->
                    memberRule.getType().matches(field.getType())
                        && memberRule.getName().matches(field.getName().toString()));
            if (fields.isEmpty()) {
              return;
            }
            break;
          case ALL_METHODS:
          case CLINIT:
          case INIT:
          case CONSTRUCTOR:
          case METHOD:
            break;
        }
      }
    }
  }

  // -keepclassmembers,allow* !abstract class * extends T { void <init>(); }
  private static ProguardKeepRule buildKeepClassMembersNoShrinkingOfInitializerOnSubclasses(
      DexItemFactory factory, DexClass clazz) {
    return KeepClassMembersNoShrinkingOfInitializerOnSubclassesFakeProguardRule.builder()
        .setClassNames(ProguardClassNameList.singletonList(ProguardTypeMatcher.allClassesMatcher()))
        .setClassType(ProguardClassType.CLASS)
        .setInheritanceClassName(ProguardTypeMatcher.create(clazz.getType()))
        .setInheritanceIsExtends(!clazz.isInterface())
        .setMemberRules(
            Collections.singletonList(
                ProguardMemberRule.builder()
                    .setRuleType(ProguardMemberType.INIT)
                    .setName(new IdentifierPatternWithWildcardsAndNegation("<init>"))
                    .setArguments(Collections.emptyList())
                    .setTypeMatcher(ProguardTypeMatcher.create(factory.voidType))
                    .build()))
        .setNegatedClassAccessFlags(new ProguardAccessFlags().setAbstract())
        .setOrigin(clazz.getOrigin())
        .setType(ProguardKeepRuleType.KEEP_CLASS_MEMBERS)
        .updateModifiers(
            modifiersBuilder -> modifiersBuilder.setAllowsAll().setAllowsShrinking(false).build())
        .build();
  }
}
