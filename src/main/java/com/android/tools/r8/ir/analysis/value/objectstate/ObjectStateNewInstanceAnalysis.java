// Copyright (c) 2021, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.analysis.value.objectstate;

import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexClassAndMethod;
import com.android.tools.r8.graph.ProgramField;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.ir.code.AbstractValueSupplier;
import com.android.tools.r8.ir.code.InstancePut;
import com.android.tools.r8.ir.code.Instruction;
import com.android.tools.r8.ir.code.InvokeDirect;
import com.android.tools.r8.ir.code.NewInstance;
import com.android.tools.r8.ir.code.Value;
import com.android.tools.r8.ir.optimize.info.field.InstanceFieldArgumentInitializationInfo;
import com.android.tools.r8.ir.optimize.info.field.InstanceFieldInitializationInfoCollection;
import com.android.tools.r8.shaking.AppInfoWithLiveness;
import com.android.tools.r8.utils.collections.DexClassAndFieldMap;
import com.android.tools.r8.utils.collections.ProgramFieldSet;

public class ObjectStateNewInstanceAnalysis {

  public static ObjectState computeNewInstanceObjectState(
      NewInstance newInstance,
      AppView<AppInfoWithLiveness> appView,
      ProgramMethod context,
      AbstractValueSupplier abstractValueSupplier) {
    InvokeDirect uniqueConstructorInvoke =
        newInstance.getUniqueConstructorInvoke(appView.dexItemFactory());
    if (uniqueConstructorInvoke == null) {
      return ObjectState.empty();
    }

    DexClassAndMethod singleTarget = uniqueConstructorInvoke.lookupSingleTarget(appView, context);
    if (singleTarget == null) {
      return ObjectState.empty();
    }

    InstanceFieldInitializationInfoCollection initializationInfos =
        singleTarget
            .getDefinition()
            .getOptimizationInfo()
            .getInstanceInitializerInfo(uniqueConstructorInvoke)
            .fieldInitializationInfos();
    Value newInstanceValue = newInstance.outValue();
    boolean analyzeInlinedPuts =
        appView.options().canInitNewInstanceUsingSuperclassConstructor()
            && hasInstancePutUser(newInstanceValue);
    if (initializationInfos.isEmpty() && !analyzeInlinedPuts) {
      return ObjectState.empty();
    }

    ProgramFieldSet allPutFields = ProgramFieldSet.empty();
    DexClassAndFieldMap<InstancePut> validInlinedPuts = DexClassAndFieldMap.empty();
    if (analyzeInlinedPuts) {
      allPutFields = ProgramFieldSet.create();
      validInlinedPuts =
          collectInlinedInstancePuts(
              newInstance, uniqueConstructorInvoke, singleTarget, appView, context, allPutFields);
    }
    ProgramFieldSet overriddenFields = allPutFields;

    ObjectState.Builder builder = ObjectState.builder();
    initializationInfos.forEach(
        appView,
        (field, initializationInfo) -> {
          if (overriddenFields.contains(field.getReference())) {
            return;
          }
          // If the instance field is no longer written, then ignore.
          if (!appView.appInfo().isFieldWritten(field)) {
            return;
          }
          // If the instance field is not written only in the instance initializer, then we can't
          // conclude that this field will have a constant value.
          //
          // We have special handling for library fields that satisfy the property that they are
          // only written in their corresponding instance initializers. This is needed since we
          // don't analyze these instance initializers in the Enqueuer, as they are in the library.
          if (!appView.appInfo().isInstanceFieldWrittenOnlyInInstanceInitializers(field)
              && !appView.dexItemFactory().enumMembers.isNameOrOrdinalField(field.getReference())) {
            return;
          }
          if (initializationInfo.isArgumentInitializationInfo()) {
            InstanceFieldArgumentInitializationInfo argumentInitializationInfo =
                initializationInfo.asArgumentInitializationInfo();
            Value argument =
                uniqueConstructorInvoke.getArgument(argumentInitializationInfo.getArgumentIndex());
            builder.recordFieldHasValue(
                field, abstractValueSupplier.getAbstractValue(argument, appView, context));
          } else if (initializationInfo.isSingleValue()) {
            builder.recordFieldHasValue(field, initializationInfo.asSingleValue());
          }
        });
    validInlinedPuts.forEach(
        (field, instancePut) ->
            builder.recordFieldHasValue(
                field,
                abstractValueSupplier.getAbstractValue(instancePut.value(), appView, context)));
    return builder.build();
  }

  @SuppressWarnings("ReferenceEquality")
  private static boolean hasInstancePutUser(Value newInstanceValue) {
    for (Instruction user : newInstanceValue.aliasedUsers()) {
      if (user.isInstancePut()
          && user.asInstancePut().object().getAliasedValue() == newInstanceValue) {
        return true;
      }
    }
    return false;
  }

  // Looks for single-write instance-put instructions on newInstance in newInstance's catch-free
  // block (after uniqueConstructorInvoke, or before Object/Enum.<init>) up until newInstance
  // escapes or is read.
  @SuppressWarnings("ReferenceEquality")
  private static DexClassAndFieldMap<InstancePut> collectInlinedInstancePuts(
      NewInstance newInstance,
      InvokeDirect uniqueConstructorInvoke,
      DexClassAndMethod singleTarget,
      AppView<AppInfoWithLiveness> appView,
      ProgramMethod context,
      ProgramFieldSet allPutFields) {
    Value newInstanceValue = newInstance.outValue();
    ProgramFieldSet multiplePutFields = ProgramFieldSet.create();
    boolean hasPhiUser = newInstanceValue.hasPhiUsers();
    // Always populate allPutFields even if hasPhiUser is true, so overridden fields are skipped
    // when reading constructor initializationInfos.
    for (Instruction user : newInstanceValue.aliasedUsers()) {
      if (user.isAssume() && user.outValue().hasPhiUsers()) {
        hasPhiUser = true;
      } else if (user.isInstancePut()
          && user.asInstancePut().object().getAliasedValue() == newInstanceValue) {
        ProgramField resolvedField =
            user.asInstancePut().resolveField(appView, context).getSingleProgramField();
        if (resolvedField != null && !allPutFields.add(resolvedField)) {
          multiplePutFields.add(resolvedField);
        }
      }
    }

    if (hasPhiUser
        || newInstance.getBlock().hasCatchHandlers()
        || uniqueConstructorInvoke.getBlock() != newInstance.getBlock()) {
      return DexClassAndFieldMap.empty();
    }

    DexClassAndFieldMap<InstancePut> validInlinedPuts = DexClassAndFieldMap.create();
    boolean isTrivialLibraryConstructor =
        singleTarget
                .getReference()
                .isIdenticalTo(appView.dexItemFactory().objectMembers.constructor)
            || singleTarget
                .getReference()
                .isIdenticalTo(appView.dexItemFactory().enumMembers.constructor);
    boolean seenUniqueConstructorInvoke = false;
    for (Instruction instruction : newInstance.getBlock().instructionsAfter(newInstance)) {
      if (instruction == uniqueConstructorInvoke) {
        seenUniqueConstructorInvoke = true;
        continue;
      }
      if (instruction.isInstancePut()) {
        InstancePut instancePut = instruction.asInstancePut();
        if (instancePut.object().getAliasedValue() == newInstanceValue) {
          if (instancePut.value().getAliasedValue() == newInstanceValue) {
            break;
          }
          ProgramField field = instancePut.resolveField(appView, context).getSingleProgramField();
          if (field != null
              && (seenUniqueConstructorInvoke || isTrivialLibraryConstructor)
              && !multiplePutFields.contains(field)
              && appView.appInfo().isSubtype(newInstance.clazz, field.getHolderType())
              && appView.appInfo().isInstanceFieldWrittenOnlyInInstanceInitializers(field)
              && appView.getKeepInfo(field).isValuePropagationAllowed(appView, field)) {
            validInlinedPuts.put(field, instancePut);
          }
          continue;
        }
      }
      if (instruction.isAssume()
          && instruction.asAssume().src().getAliasedValue() == newInstanceValue) {
        continue;
      }
      if (instruction.isStoreStoreFence()
          && instruction.getFirstOperand().getAliasedValue() == newInstanceValue) {
        continue;
      }
      if (instruction.hasInValueThatMatches(v -> v.getAliasedValue() == newInstanceValue)) {
        break;
      }
    }
    return validInlinedPuts;
  }
}
