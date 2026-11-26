// Copyright (c) 2022, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.shaking;

import static com.android.tools.r8.graph.DexLibraryClass.asLibraryClassOrNull;

import com.android.tools.r8.androidapi.AndroidApiLevelCompute;
import com.android.tools.r8.androidapi.ApiReferenceStubber;
import com.android.tools.r8.androidapi.ComputedApiLevel;
import com.android.tools.r8.dex.code.CfOrDexInstruction;
import com.android.tools.r8.graph.AppInfoWithClassHierarchy;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexClass;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexLibraryClass;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexMethodHandle;
import com.android.tools.r8.graph.DexReference;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.graph.UseRegistry;
import com.android.tools.r8.ir.desugar.apimodel.ApiInvokeOutlinerDesugaring;
import com.android.tools.r8.ir.desugar.apimodel.ApiInvokeOutlinerDesugaring.InstructionKind;
import com.android.tools.r8.utils.AndroidApiLevelUtils;
import com.android.tools.r8.utils.internal.collections.Pair;
import java.util.ListIterator;

public class ComputeApiLevelUseRegistry extends UseRegistry<ProgramMethod> {

  private final AppInfoWithClassHierarchy appInfoWithClassHierarchy;
  private final AndroidApiLevelCompute apiLevelCompute;
  private final boolean isEnabled;
  private final boolean isLirToLirApiOutliningEnabled;
  private ComputedApiLevel maxApiReferenceLevel;

  public ComputeApiLevelUseRegistry(
      AppView<?> appView, ProgramMethod context, AndroidApiLevelCompute apiLevelCompute) {
    super(appView, context);
    this.appInfoWithClassHierarchy = appView.appInfoForDesugaring();
    this.apiLevelCompute = apiLevelCompute;
    isEnabled = apiLevelCompute.isEnabled();
    isLirToLirApiOutliningEnabled =
        appView.options().apiModelingOptions().isLirToLirApiOutliningEnabled(appView);
    maxApiReferenceLevel = appView.computedMinApiLevel();
  }

  @Override
  public void registerInitClass(DexType clazz) {
    // Intentionally empty since init class as synthesized.
  }

  @Override
  public void registerInvokeVirtual(DexMethod invokedMethod) {
    joinMaxApiReferenceLevel(invokedMethod, InstructionKind.INVOKEVIRTUAL);
  }

  @Override
  public void registerInvokeDirect(DexMethod invokedMethod) {
    joinMaxApiReferenceLevel(invokedMethod, null);
  }

  @Override
  public void registerInvokeStatic(DexMethod invokedMethod) {
    joinMaxApiReferenceLevel(invokedMethod, InstructionKind.INVOKESTATIC);
  }

  @Override
  public void registerInvokeInterface(DexMethod invokedMethod) {
    joinMaxApiReferenceLevel(invokedMethod, InstructionKind.INVOKEINTERFACE);
  }

  @Override
  public void registerInvokeSuper(DexMethod invokedMethod) {
    joinMaxApiReferenceLevel(invokedMethod, null);
  }

  @Override
  public void registerInstanceFieldRead(DexField field) {
    joinMaxApiReferenceLevel(field, InstructionKind.IGET);
  }

  @Override
  public void registerInstanceFieldReadFromMethodHandle(DexField field) {
    joinMaxApiReferenceLevel(field, null);
  }

  @Override
  public void registerInstanceFieldWrite(DexField field) {
    joinMaxApiReferenceLevel(field, InstructionKind.IPUT);
  }

  @Override
  public void registerInstanceFieldWriteFromMethodHandle(DexField field) {
    joinMaxApiReferenceLevel(field, null);
  }

  @Override
  public void registerNewInstance(DexType type) {
    joinMaxApiReferenceLevel(type, null);
  }

  @Override
  public void registerStaticFieldRead(DexField field) {
    joinMaxApiReferenceLevel(field, InstructionKind.SGET);
  }

  @Override
  public void registerStaticFieldReadFromMethodHandle(DexField field) {
    joinMaxApiReferenceLevel(field, null);
  }

  @Override
  public void registerStaticFieldWrite(DexField field) {
    joinMaxApiReferenceLevel(field, InstructionKind.SPUT);
  }

  @Override
  public void registerStaticFieldWriteFromMethodHandle(DexField field) {
    joinMaxApiReferenceLevel(field, null);
  }

  @Override
  public void registerConstClass(
      DexType type,
      ListIterator<? extends CfOrDexInstruction> iterator,
      boolean ignoreCompatRules) {
    joinMaxApiReferenceLevel(type, InstructionKind.CONSTCLASS);
  }

  @Override
  public void registerCheckCast(DexType type, boolean ignoreCompatRules) {
    joinMaxApiReferenceLevel(type, InstructionKind.CHECKCAST);
  }

  @Override
  public void registerSafeCheckCast(DexType type) {
    joinMaxApiReferenceLevel(type, InstructionKind.CHECKCAST);
  }

  @Override
  public void registerTypeReference(DexType type) {
    // Type references are OK as long as we do not have a use on them.
  }

  @Override
  public void registerInstanceOf(DexType type) {
    joinMaxApiReferenceLevel(type, InstructionKind.INSTANCEOF);
  }

  @Override
  public void registerExceptionGuard(DexType guard) {
    // Type references as exception guard are OK for stubbed exception guards as they are always
    // present at runtime.
    setMaxApiReferenceLevelForGuard(guard);
  }

  @Override
  public void registerMethodHandle(DexMethodHandle methodHandle, MethodHandleUse use) {
    super.registerMethodHandle(methodHandle, use);
  }

  private void joinMaxApiReferenceLevel(DexReference reference, InstructionKind instructionKind) {
    if (isEnabled) {
      if (reference.isDexType()) {
        DexType type = reference.asDexType();
        ComputedApiLevel referenceApiLevel =
            apiLevelCompute.computeApiLevelForLibraryReference(type);
        if (instructionKind != null
            && isLirToLirApiOutliningEnabled
            && type.isClassType()
            && referenceApiLevel.isKnownApiLevel()
            && referenceApiLevel.isGreaterThan(appView.computedMinApiLevel())) {
          DexLibraryClass holder = asLibraryClassOrNull(appView.definitionFor(type));
          if (holder != null
              && ApiInvokeOutlinerDesugaring.willOutline(
                  appView,
                  instructionKind,
                  type,
                  Pair.create(holder, referenceApiLevel),
                  getContext())) {
            referenceApiLevel = appView.computedMinApiLevel();
          }
        }
        maxApiReferenceLevel = maxApiReferenceLevel.max(referenceApiLevel);
      } else if (!reference.getContextType().isClassType()) {
        maxApiReferenceLevel = maxApiReferenceLevel.max(appView.computedMinApiLevel());
      } else {
        DexClass holder = appView.definitionFor(reference.getContextType());
        ComputedApiLevel referenceApiLevel = ComputedApiLevel.unknown();
        if (holder != null) {
          Pair<DexClass, ComputedApiLevel> classAndApiLevel =
              AndroidApiLevelUtils.findAndComputeApiLevelForLibraryDefinition(
                  appView, appInfoWithClassHierarchy, holder, reference.asDexMember());
          referenceApiLevel = classAndApiLevel.getSecond();
          if (instructionKind != null
              && isLirToLirApiOutliningEnabled
              && referenceApiLevel.isKnownApiLevel()
              && referenceApiLevel.isGreaterThan(appView.computedMinApiLevel())
              && ApiInvokeOutlinerDesugaring.willOutline(
                  appView, instructionKind, reference, classAndApiLevel, getContext())) {
            referenceApiLevel = appView.computedMinApiLevel();
          }
        }
        maxApiReferenceLevel = maxApiReferenceLevel.max(referenceApiLevel);
      }
    }
  }

  private void setMaxApiReferenceLevelForGuard(DexType type) {
    if (isEnabled) {
      ComputedApiLevel computedApiLevel = apiLevelCompute.computeApiLevelForLibraryReference(type);
      if (ApiReferenceStubber.isNeverStubbedType(type, appInfoWithClassHierarchy.dexItemFactory())
          || appInfoWithClassHierarchy.options().canHaveDalvikCatchHandlerVerificationBug()
          || computedApiLevel.isUnknownApiLevel()) {
        maxApiReferenceLevel = maxApiReferenceLevel.max(computedApiLevel);
      }
    }
  }

  @SuppressWarnings("HidingField")
  public ComputedApiLevel getMaxApiReferenceLevel() {
    return maxApiReferenceLevel;
  }
}
