// Copyright (c) 2020, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.analysis.type;

import static com.android.tools.r8.ir.code.Opcodes.ASSUME;
import static com.android.tools.r8.ir.code.Opcodes.CHECK_CAST;
import static com.android.tools.r8.ir.code.Opcodes.IF;
import static com.android.tools.r8.ir.code.Opcodes.INSTANCE_GET;
import static com.android.tools.r8.ir.code.Opcodes.INSTANCE_PUT;
import static com.android.tools.r8.ir.code.Opcodes.INVOKE_DIRECT;
import static com.android.tools.r8.ir.code.Opcodes.INVOKE_INTERFACE;
import static com.android.tools.r8.ir.code.Opcodes.INVOKE_STATIC;
import static com.android.tools.r8.ir.code.Opcodes.INVOKE_SUPER;
import static com.android.tools.r8.ir.code.Opcodes.INVOKE_VIRTUAL;
import static com.android.tools.r8.ir.code.Opcodes.RETURN;
import static com.android.tools.r8.ir.code.Opcodes.STATIC_PUT;

import com.android.tools.r8.graph.AppInfoWithClassHierarchy;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexClassAndMember;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.FieldResolutionResult;
import com.android.tools.r8.graph.MemberResolutionResult;
import com.android.tools.r8.graph.MethodResolutionResult;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.ir.code.Assume;
import com.android.tools.r8.ir.code.InstanceGet;
import com.android.tools.r8.ir.code.InstancePut;
import com.android.tools.r8.ir.code.Instruction;
import com.android.tools.r8.ir.code.InstructionOrPhi;
import com.android.tools.r8.ir.code.InvokeMethod;
import com.android.tools.r8.ir.code.InvokeSuper;
import com.android.tools.r8.ir.code.Phi;
import com.android.tools.r8.ir.code.StaticPut;
import com.android.tools.r8.ir.code.Value;
import com.android.tools.r8.utils.internal.ObjectUtils;
import com.android.tools.r8.utils.internal.collections.WorkList;
import java.util.function.BiFunction;

public class TypeUtils {

  private static class UserAndValuePair {

    final InstructionOrPhi user;
    final Value value;

    UserAndValuePair(InstructionOrPhi user, Value value) {
      this.user = user;
      this.value = value;
    }

    @Override
    @SuppressWarnings({"EqualsGetClass", "ReferenceEquality"})
    public boolean equals(Object obj) {
      if (this == obj) {
        return true;
      }
      if (obj == null || getClass() != obj.getClass()) {
        return false;
      }
      UserAndValuePair pair = (UserAndValuePair) obj;
      return user == pair.user && value == pair.value;
    }

    @Override
    public int hashCode() {
      return ObjectUtils.hashLL(user, value);
    }
  }

  /**
   * Returns the "use type" of a given value {@link Value}, i.e., the weakest static type that this
   * value must have in order for the program to type check.
   */
  public static TypeElement computeUseType(AppView<?> appView, ProgramMethod context, Value value) {
    return internalComputeUseType(appView, context.getHolderType(), context.getReturnType(), value);
  }

  /**
   * Returns the "use type" of a given value {@link Value}, i.e., the weakest static type that this
   * value must have in order for the program to type check.
   */
  public static TypeElement computeUseType(AppView<?> appView, DexType returnType, Value value) {
    return internalComputeUseType(appView, null, returnType, value);
  }

  private static TypeElement internalComputeUseType(
      AppView<?> appView, DexType contextHolder, DexType returnType, Value value) {
    AppInfoWithClassHierarchy appInfo = appView.appInfoForDesugaring();
    BiFunction<TypeElement, TypeElement, TypeElement> meet = (s, t) -> meet(s, t, appView, appInfo);
    TypeElement staticType = value.getType();
    TypeElement useType = TypeElement.getBottom();
    WorkList<UserAndValuePair> users = WorkList.newEqualityWorkList();
    enqueueUsers(value, users);
    while (users.hasNext()) {
      UserAndValuePair item = users.next();
      InstructionOrPhi user = item.user;
      if (user.isPhi()) {
        enqueueUsers(user.asPhi(), users);
      } else {
        Instruction instruction = user.asInstruction();
        TypeElement instructionUseType =
            computeUseTypeForInstruction(
                appView, appInfo, contextHolder, returnType, instruction, item.value, meet, users);
        useType = meet.apply(useType, instructionUseType);
        if (useType.isTop()) {
          // Bail-out.
          if (staticType.isInt()
              && appView.options().canHaveDalvikIntUsedAsNonIntPrimitiveTypeBug()) {
            return useType;
          }
          return staticType;
        }
        if (useType.equalUpToNullability(staticType)) {
          if (staticType.isInt()
              && appView.options().canHaveDalvikIntUsedAsNonIntPrimitiveTypeBug()) {
            // We need to consider all usages. We need to return TOP if we find a use typed as
            // boolean/byte/char/short and compile to Dalvik.
            continue;
          }
          // Bail-out.
          return staticType;
        }
      }
    }
    return useType;
  }

  private static void enqueueUsers(Value value, WorkList<UserAndValuePair> users) {
    for (Instruction user : value.uniqueUsers()) {
      users.addIfNotSeen(new UserAndValuePair(user, value));
    }
    for (Phi user : value.uniquePhiUsers()) {
      users.addIfNotSeen(new UserAndValuePair(user, value));
    }
  }

  private static TypeElement computeUseTypeForInstruction(
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo,
      DexType contextHolder,
      DexType returnType,
      Instruction instruction,
      Value value,
      BiFunction<TypeElement, TypeElement, TypeElement> meet,
      WorkList<UserAndValuePair> users) {
    switch (instruction.opcode()) {
      case ASSUME:
        return computeUseTypeForAssume(instruction.asAssume(), users);
      case CHECK_CAST:
      case IF:
        return TypeElement.getBottom();
      case INSTANCE_GET:
        return computeUseTypeForInstanceGet(
            appView, appInfo, contextHolder, instruction.asInstanceGet(), meet);
      case INSTANCE_PUT:
        return computeUseTypeForInstancePut(
            appView, appInfo, contextHolder, instruction.asInstancePut(), value, meet);
      case INVOKE_DIRECT:
      case INVOKE_INTERFACE:
      case INVOKE_STATIC:
      case INVOKE_VIRTUAL:
        return computeUseTypeForInvoke(
            appView, appInfo, contextHolder, instruction.asInvokeMethod(), value, meet);
      case INVOKE_SUPER:
        return computeUseTypeForInvokeSuper(
            appView, appInfo, contextHolder, instruction.asInvokeSuper(), value, meet);
      case RETURN:
        return computeUseTypeForReturn(appView, returnType);
      case STATIC_PUT:
        return computeUseTypeForStaticPut(appView, instruction.asStaticPut());
      default:
        // Bail out for unhandled instructions.
        return TypeElement.getTop();
    }
  }

  private static TypeElement computeUseTypeForAssume(
      Assume assume, WorkList<UserAndValuePair> users) {
    enqueueUsers(assume.outValue(), users);
    return TypeElement.getBottom();
  }

  private static TypeElement computeUseTypeForInstanceGet(
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo,
      DexType contextHolder,
      InstanceGet instanceGet,
      BiFunction<TypeElement, TypeElement, TypeElement> meet) {
    return computeFieldReceiverUseType(
        appView, appInfo, contextHolder, instanceGet.getField(), meet);
  }

  @SuppressWarnings("ReferenceEquality")
  private static TypeElement computeUseTypeForInstancePut(
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo,
      DexType contextHolder,
      InstancePut instancePut,
      Value value,
      BiFunction<TypeElement, TypeElement, TypeElement> meet) {
    DexField field = instancePut.getField();
    TypeElement useType = TypeElement.getBottom();
    if (instancePut.object() == value) {
      useType =
          meet.apply(
              useType, computeFieldReceiverUseType(appView, appInfo, contextHolder, field, meet));
    }
    if (instancePut.value() == value) {
      useType = meet.apply(useType, toTypeElementOrTop(field.getType(), appView));
    }
    return useType;
  }

  private static TypeElement computeFieldReceiverUseType(
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo,
      DexType contextHolder,
      DexField field,
      BiFunction<TypeElement, TypeElement, TypeElement> meet) {
    DexType holderType = field.getHolderType();
    if (!needsProtectedReceiverCheck(appView, appInfo, contextHolder, holderType)) {
      return toReferenceTypeElement(holderType, appView);
    }
    FieldResolutionResult resolutionResult = appInfo.resolveField(field);
    return computeMemberReceiverUseType(
        appView, appInfo, contextHolder, holderType, resolutionResult, meet);
  }

  @SuppressWarnings("ReferenceEquality")
  private static TypeElement computeUseTypeForInvokeSuper(
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo,
      DexType contextHolder,
      InvokeSuper invoke,
      Value value,
      BiFunction<TypeElement, TypeElement, TypeElement> meet) {
    // Verification dictates that the receiver of an invoke-super call must be a subtype of the
    // declaring class, i.e., it is not sufficient that the receiver is a subtype of the
    // symbolic holder type.
    if (invoke.getReceiver() == value) {
      return TypeElement.getTop();
    }
    return computeUseTypeForInvoke(appView, appInfo, contextHolder, invoke, value, meet);
  }

  @SuppressWarnings("ReferenceEquality")
  private static TypeElement computeUseTypeForInvoke(
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo,
      DexType contextHolder,
      InvokeMethod invoke,
      Value value,
      BiFunction<TypeElement, TypeElement, TypeElement> meet) {
    TypeElement useType = TypeElement.getBottom();
    for (int argumentIndex = 0; argumentIndex < invoke.arguments().size(); argumentIndex++) {
      Value argument = invoke.getArgument(argumentIndex);
      if (argument != value) {
        continue;
      }
      TypeElement useTypeForArgument;
      if (argumentIndex == 0 && invoke.isInvokeVirtual()) {
        useTypeForArgument =
            computeVirtualInvokeReceiverUseType(
                appView, appInfo, contextHolder, invoke.getInvokedMethod(), meet);
      } else {
        useTypeForArgument =
            toTypeElementOrTop(
                invoke.getInvokedMethod().getArgumentType(argumentIndex, invoke.isInvokeStatic()),
                appView);
      }
      useType = meet.apply(useType, useTypeForArgument);
    }
    assert !useType.isBottom();
    return useType;
  }

  private static TypeElement computeVirtualInvokeReceiverUseType(
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo,
      DexType contextHolder,
      DexMethod method,
      BiFunction<TypeElement, TypeElement, TypeElement> meet) {
    DexType holderType = method.getHolderType();
    if (!needsProtectedReceiverCheck(appView, appInfo, contextHolder, holderType)) {
      return toReferenceTypeElement(holderType, appView);
    }
    MethodResolutionResult resolutionResult = appInfo.resolveMethodOnClassHolder(method);
    return computeMemberReceiverUseType(
        appView, appInfo, contextHolder, holderType, resolutionResult, meet);
  }

  private static boolean needsProtectedReceiverCheck(
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo,
      DexType contextHolder,
      DexType holderType) {
    // Only needed when generating class files; Dalvik/ART do not enforce the JVMS 4.10.1.8
    // protected receiver assignability constraint.
    return contextHolder != null
        && appView.options().isGeneratingClassFiles()
        && holderType.isClassType()
        && !appInfo.isSubtype(holderType, contextHolder);
  }

  private static TypeElement computeMemberReceiverUseType(
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo,
      DexType contextHolder,
      DexType holderType,
      // SuccessfulMemberResolutionResult<?, ?> resolutionResult,
      MemberResolutionResult<?, ?> resolutionResult,
      BiFunction<TypeElement, TypeElement, TypeElement> meet) {
    DexClassAndMember<?, ?> resolvedMember = resolutionResult.getResolutionPair();
    if (resolvedMember == null) {
      // Bail out conservatively if the member cannot be resolved.
      return TypeElement.getTop();
    }
    TypeElement holderUseType = toReferenceTypeElement(holderType, appView);
    if (!resolvedMember.getAccessFlags().isProtected()
        || !appInfo.isSubtype(contextHolder, resolvedMember.getHolderType())) {
      return holderUseType;
    }
    // JVMS 4.10.1.8: accessing a protected member of a superclass in another package requires the
    // receiver to be assignable to the current class. Preserve this constraint regardless of
    // whether the classes are currently in the same package, as repackaging or class merging may
    // later place them in different packages.
    return meet.apply(holderUseType, toReferenceTypeElement(contextHolder, appView));
  }

  private static TypeElement computeUseTypeForReturn(AppView<?> appView, DexType returnType) {
    return toTypeElementOrTop(returnType, appView);
  }

  private static TypeElement computeUseTypeForStaticPut(AppView<?> appView, StaticPut staticPut) {
    return toTypeElementOrTop(staticPut.getField().getType(), appView);
  }

  private static TypeElement meet(
      TypeElement type, TypeElement other, AppView<?> appView, AppInfoWithClassHierarchy appInfo) {
    if (other.isBottom()) {
      return type;
    }
    if (type.isBottom()) {
      return other;
    }
    if (type.isTop() || other.isTop()) {
      return TypeElement.getTop();
    }
    if (type.equalUpToNullability(other)) {
      if (type.isReferenceType()) {
        if (!type.nullability().equals(other.nullability())) {
          return type.asReferenceType()
              .getOrCreateVariant(type.nullability().meet(other.nullability()));
        }
      }
      return type;
    }
    if (type.isPrimitiveType()) {
      return type.join(other, appView);
    }
    assert type.isReferenceType();
    assert other.isReferenceType();
    assert !type.isNullType();
    assert !other.isNullType();
    if (type.isArrayType() || other.isArrayType()) {
      return TypeElement.getTop();
    }
    assert type.isClassType();
    assert other.isClassType();
    if (isClassTypeSubtype(type.asClassType(), other.asClassType(), appView, appInfo)) {
      if (type.nullability().equals(other.nullability())) {
        return type;
      }
      return type.asClassType().getOrCreateVariant(type.nullability().meet(other.nullability()));
    }
    if (isClassTypeSubtype(other.asClassType(), type.asClassType(), appView, appInfo)) {
      if (type.nullability().equals(other.nullability())) {
        return other;
      }
      return other.asClassType().getOrCreateVariant(type.nullability().meet(other.nullability()));
    }
    return TypeElement.getTop();
  }

  private static boolean isClassTypeSubtype(
      ClassTypeElement type,
      ClassTypeElement other,
      AppView<?> appView,
      AppInfoWithClassHierarchy appInfo) {
    if (appView.enableWholeProgramOptimizations()) {
      return type.lessThanOrEqualUpToNullability(other, appView);
    }
    assert type.getInterfaces().isEmpty();
    assert other.getInterfaces().isEmpty();
    return appInfo.isSubtype(type.getClassType(), other.getClassType());
  }

  private static TypeElement toReferenceTypeElement(DexType type, AppView<?> appView) {
    assert type.isReferenceType();
    return type.toTypeElement(appView);
  }

  private static TypeElement toTypeElementOrTop(DexType type, AppView<?> appView) {
    if (appView.options().canHaveDalvikIntUsedAsNonIntPrimitiveTypeBug()) {
      switch (type.getDescriptor().getFirstByteAsChar()) {
        case 'B':
        case 'C':
        case 'S':
        case 'Z':
          return TypeElement.getTop();
        default:
          break;
      }
    }
    return type.toTypeElement(appView);
  }
}
