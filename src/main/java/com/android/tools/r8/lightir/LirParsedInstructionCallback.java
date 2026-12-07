// Copyright (c) 2022, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.lightir;

import com.android.tools.r8.graph.DexCallSite;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexMethodHandle;
import com.android.tools.r8.graph.DexProto;
import com.android.tools.r8.graph.DexReference;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.OriginalFieldWitness;
import com.android.tools.r8.ir.code.IfType;
import com.android.tools.r8.ir.code.MemberType;
import com.android.tools.r8.ir.code.NumberConversionType;
import com.android.tools.r8.ir.code.NumericType;
import com.android.tools.r8.ir.optimize.outliner.bottomup.Outline;
import com.android.tools.r8.lightir.LirBuilder.FillArrayPayload;
import com.android.tools.r8.lightir.LirBuilder.IntSwitchPayload;
import com.android.tools.r8.lightir.LirBuilder.NameComputationPayload;
import com.android.tools.r8.lightir.LirBuilder.RecordFieldValuesPayload;
import com.android.tools.r8.lightir.LirBuilder.StringConcatPayload;
import com.android.tools.r8.lightir.LirBuilder.StringSwitchPayload;
import com.android.tools.r8.naming.dexitembasedstring.NameComputationInfo;
import com.android.tools.r8.utils.internal.IntUtils;
import com.android.tools.r8.utils.internal.LongUtils;
import com.android.tools.r8.utils.internal.exceptions.Unimplemented;
import com.android.tools.r8.utils.internal.exceptions.Unreachable;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import java.util.List;

/**
 * Structured callbacks for interpreting LIR.
 *
 * <p>This callback parses the actual instructions and dispatches to instruction specific methods
 * where the parsed data is provided as arguments. Instructions that are part of a family of
 * instructions have a default implementation that will call the "instruction family" methods (e.g.,
 * onInvokeVirtual will default dispatch to onInvokedMethodInstruction).
 *
 * <p>Due to the parsing of the individual instructions, this parser has a higher overhead than
 * using the basic {@link LirInstructionView}.
 */
public abstract class LirParsedInstructionCallback implements LirInstructionCallback {

  private final LirCode code;

  public LirParsedInstructionCallback(LirCode code) {
    this.code = code;
  }

  public LirCode getCode() {
    return code;
  }

  /** Returns the index for the value associated with the current argument/instruction. */
  public abstract int getCurrentValueIndex();

  /**
   * Returns true if this callback inspects the SSA value operand lists passed to the list-based
   * callbacks (invokes, phis, filled-new-array, etc.).
   *
   * <p>Callbacks that only inspect constant operands (e.g., the use-registry and lens rewriting)
   * can return false to avoid decoding and allocating the operand lists. In that case the
   * list-based callbacks receive an empty list. Remaining operands are skipped by the iterator.
   */
  protected boolean needsValueOperandLists() {
    return true;
  }

  public final int getCurrentInstructionIndex() {
    return getCurrentValueIndex() - code.getArgumentCount();
  }

  private int getActualValueIndex(int relativeValueIndex) {
    return code.decodeValueIndex(relativeValueIndex, getCurrentValueIndex());
  }

  private int getNextValueOperand(LirInstructionView view) {
    return getActualValueIndex(view.getNextValueOperand());
  }

  private DexType getNextDexTypeOperand(LirInstructionView view) {
    return (DexType) getConstantItem(view.getNextConstantOperand());
  }

  public void onInstruction() {}

  public void onConstNull() {
    onInstruction();
  }

  public void onConstNumber(NumericType type, long value) {
    onInstruction();
  }

  public void onConstInt(int value) {
    onConstNumber(NumericType.INT, value);
  }

  public void onConstResourceNumber(int value) {
    onInstruction();
  }

  public void onConstFloat(int value) {
    onConstNumber(NumericType.FLOAT, value);
  }

  public void onConstLong(long value) {
    onConstNumber(NumericType.LONG, value);
  }

  public void onConstDouble(long value) {
    onConstNumber(NumericType.DOUBLE, value);
  }

  public void onConstString(DexString string) {
    onInstruction();
  }

  public void onDexItemBasedConstString(
      DexReference item, NameComputationInfo<?> nameComputationInfo) {
    onInstruction();
  }

  public void onConstClass(DexType type, boolean ignoreCompatRules) {
    onInstruction();
  }

  public void onConstMethodHandle(DexMethodHandle methodHandle) {
    onInstruction();
  }

  public void onConstMethodType(DexProto methodType) {
    onInstruction();
  }

  private void onArrayGetInternal(MemberType type, LirInstructionView view) {
    int array = getNextValueOperand(view);
    int index = getNextValueOperand(view);
    onArrayGet(type, array, index);
  }

  public void onArrayGet(MemberType type, int array, int index) {
    onInstruction();
  }

  private void onArrayPutInternal(MemberType type, LirInstructionView view) {
    int array = getNextValueOperand(view);
    int index = getNextValueOperand(view);
    int value = getNextValueOperand(view);
    onArrayPut(type, array, index, value);
  }

  public void onArrayPut(MemberType type, int array, int index, int value) {
    onInstruction();
  }

  public void onBinop(NumericType type, int left, int right) {
    onInstruction();
  }

  public void onArithmeticBinop(NumericType type, int left, int right) {
    onBinop(type, left, right);
  }

  public void onAdd(NumericType type, int leftValueIndex, int rightValueIndex) {
    onArithmeticBinop(type, leftValueIndex, rightValueIndex);
  }

  public void onAddInt(int leftValueIndex, int rightValueIndex) {
    onAdd(NumericType.INT, leftValueIndex, rightValueIndex);
  }

  public void onAddLong(int leftValueIndex, int rightValueIndex) {
    onAdd(NumericType.LONG, leftValueIndex, rightValueIndex);
  }

  public void onAddFloat(int leftValueIndex, int rightValueIndex) {
    onAdd(NumericType.FLOAT, leftValueIndex, rightValueIndex);
  }

  public void onAddDouble(int leftValueIndex, int rightValueIndex) {
    onAdd(NumericType.DOUBLE, leftValueIndex, rightValueIndex);
  }

  public void onStoreStoreFence(int value) {
    onInstruction();
  }

  public void onSub(NumericType type, int leftValueIndex, int rightValueIndex) {
    onArithmeticBinop(type, leftValueIndex, rightValueIndex);
  }

  public void onSubInt(int leftValueIndex, int rightValueIndex) {
    onSub(NumericType.INT, leftValueIndex, rightValueIndex);
  }

  public void onSubLong(int leftValueIndex, int rightValueIndex) {
    onSub(NumericType.LONG, leftValueIndex, rightValueIndex);
  }

  public void onSubFloat(int leftValueIndex, int rightValueIndex) {
    onSub(NumericType.FLOAT, leftValueIndex, rightValueIndex);
  }

  public void onSubDouble(int leftValueIndex, int rightValueIndex) {
    onSub(NumericType.DOUBLE, leftValueIndex, rightValueIndex);
  }

  public void onMul(NumericType type, int leftValueIndex, int rightValueIndex) {
    onArithmeticBinop(type, leftValueIndex, rightValueIndex);
  }

  public void onMulInt(int leftValueIndex, int rightValueIndex) {
    onMul(NumericType.INT, leftValueIndex, rightValueIndex);
  }

  public void onMulLong(int leftValueIndex, int rightValueIndex) {
    onMul(NumericType.LONG, leftValueIndex, rightValueIndex);
  }

  public void onMulFloat(int leftValueIndex, int rightValueIndex) {
    onMul(NumericType.FLOAT, leftValueIndex, rightValueIndex);
  }

  public void onMulDouble(int leftValueIndex, int rightValueIndex) {
    onMul(NumericType.DOUBLE, leftValueIndex, rightValueIndex);
  }

  public void onDiv(NumericType type, int leftValueIndex, int rightValueIndex) {
    onArithmeticBinop(type, leftValueIndex, rightValueIndex);
  }

  public void onDivInt(int leftValueIndex, int rightValueIndex) {
    onDiv(NumericType.INT, leftValueIndex, rightValueIndex);
  }

  public void onDivLong(int leftValueIndex, int rightValueIndex) {
    onDiv(NumericType.LONG, leftValueIndex, rightValueIndex);
  }

  public void onDivFloat(int leftValueIndex, int rightValueIndex) {
    onDiv(NumericType.FLOAT, leftValueIndex, rightValueIndex);
  }

  public void onDivDouble(int leftValueIndex, int rightValueIndex) {
    onDiv(NumericType.DOUBLE, leftValueIndex, rightValueIndex);
  }

  public void onRem(NumericType type, int leftValueIndex, int rightValueIndex) {
    onArithmeticBinop(type, leftValueIndex, rightValueIndex);
  }

  public void onRemInt(int leftValueIndex, int rightValueIndex) {
    onRem(NumericType.INT, leftValueIndex, rightValueIndex);
  }

  public void onRemLong(int leftValueIndex, int rightValueIndex) {
    onRem(NumericType.LONG, leftValueIndex, rightValueIndex);
  }

  public void onRemFloat(int leftValueIndex, int rightValueIndex) {
    onRem(NumericType.FLOAT, leftValueIndex, rightValueIndex);
  }

  public void onRemDouble(int leftValueIndex, int rightValueIndex) {
    onRem(NumericType.DOUBLE, leftValueIndex, rightValueIndex);
  }

  public void onNeg(NumericType type, int value) {
    onInstruction();
  }

  public void onNot(NumericType type, int value) {
    onInstruction();
  }

  private void onLogicalBinopInternal(int opcode, LirInstructionView view) {
    int left = getNextValueOperand(view);
    int right = getNextValueOperand(view);
    switch (opcode) {
      case LirOpcodes.ISHL:
        onShl(NumericType.INT, left, right);
        return;
      case LirOpcodes.LSHL:
        onShl(NumericType.LONG, left, right);
        return;
      case LirOpcodes.ISHR:
        onShr(NumericType.INT, left, right);
        return;
      case LirOpcodes.LSHR:
        onShr(NumericType.LONG, left, right);
        return;
      case LirOpcodes.IUSHR:
        onUshr(NumericType.INT, left, right);
        return;
      case LirOpcodes.LUSHR:
        onUshr(NumericType.LONG, left, right);
        return;
      case LirOpcodes.IAND:
        onAnd(NumericType.INT, left, right);
        return;
      case LirOpcodes.LAND:
        onAnd(NumericType.LONG, left, right);
        return;
      case LirOpcodes.IOR:
        onOr(NumericType.INT, left, right);
        return;
      case LirOpcodes.LOR:
        onOr(NumericType.LONG, left, right);
        return;
      case LirOpcodes.IXOR:
        onXor(NumericType.INT, left, right);
        return;
      case LirOpcodes.LXOR:
        onXor(NumericType.LONG, left, right);
        return;
      default:
        throw new Unreachable("Unexpected logical binop: " + opcode);
    }
  }

  public void onLogicalBinop(NumericType type, int left, int right) {
    onBinop(type, left, right);
  }

  public void onShl(NumericType type, int left, int right) {
    onLogicalBinop(type, left, right);
  }

  public void onShr(NumericType type, int left, int right) {
    onLogicalBinop(type, left, right);
  }

  public void onUshr(NumericType type, int left, int right) {
    onLogicalBinop(type, left, right);
  }

  public void onAnd(NumericType type, int left, int right) {
    onLogicalBinop(type, left, right);
  }

  public void onOr(NumericType type, int left, int right) {
    onLogicalBinop(type, left, right);
  }

  public void onXor(NumericType type, int left, int right) {
    onLogicalBinop(type, left, right);
  }

  public void onNumberConversion(NumberConversionType type, int value) {
    onInstruction();
  }

  private void onIfInternal(IfType ifKind, LirInstructionView view) {
    int blockIndex = view.getNextBlockOperand();
    int valueIndex = getNextValueOperand(view);
    onIf(ifKind, blockIndex, valueIndex);
  }

  public void onIf(IfType ifKind, int blockIndex, int valueIndex) {
    onInstruction();
  }

  private void onIfCmpInternal(IfType ifKind, LirInstructionView view) {
    int blockIndex = view.getNextBlockOperand();
    int leftValueIndex = getNextValueOperand(view);
    int rightValueIndex = getNextValueOperand(view);
    onIfCmp(ifKind, blockIndex, leftValueIndex, rightValueIndex);
  }

  public void onIfCmp(IfType ifKind, int blockIndex, int leftValueIndex, int rightValueIndex) {
    onInstruction();
  }

  public void onGoto(int blockIndex) {
    onInstruction();
  }

  public void onIntSwitch(int value, IntSwitchPayload payload) {
    onInstruction();
  }

  public void onStringSwitch(int value, StringSwitchPayload payload) {
    onInstruction();
  }

  public void onFallthrough() {
    onInstruction();
  }

  public void onMoveException(DexType exceptionType) {
    onInstruction();
  }

  public void onDebugLocalWrite(int srcIndex) {
    onInstruction();
  }

  public void onDebugLocalRead() {
    onInstruction();
  }

  public void onInvokeMultiNewArray(DexType type, IntList arguments) {
    onInstruction();
  }

  public void onNewArrayFilled(DexType type, IntList arguments) {
    onInstruction();
  }

  public void onNewArrayFilledData(int elementWidth, long size, short[] data, int src) {
    onInstruction();
  }

  public void onInvokeMethodInstruction(DexMethod method, IntList arguments) {
    onInstruction();
  }

  public void onInvokeDirect(DexMethod method, IntList arguments, boolean isInterface) {
    onInvokeMethodInstruction(method, arguments);
  }

  public void onInvokeSuper(DexMethod method, IntList arguments, boolean isInterface) {
    onInvokeMethodInstruction(method, arguments);
  }

  public void onInvokeVirtual(DexMethod method, IntList arguments) {
    onInvokeMethodInstruction(method, arguments);
  }

  public void onInvokeStatic(DexMethod method, IntList arguments, boolean isInterface) {
    onInvokeMethodInstruction(method, arguments);
  }

  public void onInvokeInterface(DexMethod method, IntList arguments) {
    onInvokeMethodInstruction(method, arguments);
  }

  public void onInvokeCustom(DexCallSite callSite, IntList arguments) {
    onInstruction();
  }

  public void onInvokePolymorphic(DexMethod target, DexProto proto, IntList arguments) {
    onInstruction();
  }

  public void onNewInstance(DexType clazz) {
    onInstruction();
  }

  public void onFieldInstruction(DexField field) {
    onInstruction();
  }

  public void onStaticGet(DexField field) {
    onFieldInstruction(field);
  }

  public void onStaticPut(DexField field, int value) {
    onFieldInstruction(field);
  }

  public void onInstanceGet(DexField field, int object) {
    onFieldInstruction(field);
  }

  public void onInstancePut(DexField field, int object, int value) {
    onFieldInstruction(field);
  }

  public void onNewArrayEmpty(DexType type, int size) {
    onInstruction();
  }

  public void onThrow(int exception) {
    onInstruction();
  }

  public void onOutlineMarker(Outline outline, IntList arguments) {
    onInstruction();
  }

  public void onStringConcat(DexType[] argTypes, List<DexString> argConstants, IntList arguments) {
    onInstruction();
  }

  public void onReturnVoid() {
    onInstruction();
  }

  public void onReturn(int value) {
    onInstruction();
  }

  public void onArrayLength(int arrayValueIndex) {
    onInstruction();
  }

  public void onAssumeIntRange(int value, int minInclusive, int maxInclusive) {
    onInstruction();
  }

  public void onAssumeNonNull(int value) {
    onInstruction();
  }

  public void onCheckCast(DexType type, int value, boolean ignoreCompatRules) {
    onInstruction();
  }

  public void onSafeCheckCast(DexType type, int value) {
    onInstruction();
  }

  public void onInstanceOf(DexType type, int value) {
    onInstruction();
  }

  public void onDebugPosition() {
    onInstruction();
  }

  public void onPhi(IntList operands) {
    onInstruction();
  }

  public void onCmpInstruction(int opcode, int leftValue, int rightValue) {
    assert LirOpcodes.LCMP <= opcode && opcode <= LirOpcodes.DCMPG;
    onInstruction();
  }

  public void onMonitorInstruction(int value) {
    onInstruction();
  }

  public void onMonitorEnter(int value) {
    onMonitorInstruction(value);
  }

  public void onMonitorExit(int value) {
    onMonitorInstruction(value);
  }

  public void onNewUnboxedEnumInstance(DexType type, int ordinal) {
    onInstruction();
  }

  public void onInitClass(DexType clazz) {
    onInstruction();
  }

  public void onRecordFieldValues(DexField[] fields, IntList values) {
    onInstruction();
  }

  public void onOriginalFieldWitness(OriginalFieldWitness witness, int value) {
    onInstruction();
  }

  private LirConstant getConstantItem(int index) {
    return code.getConstantItem(index);
  }

  @Override
  public void onInstructionView(LirInstructionView view) {
    int opcode = view.getOpcode();
    switch (opcode) {
      case LirOpcodes.ACONST_NULL:
        {
          onConstNull();
          return;
        }
      case LirOpcodes.LDC:
        {
          LirConstant item = getConstantItem(view.getNextConstantOperand());
          if (item instanceof DexString) {
            onConstString((DexString) item);
            return;
          }
          if (item instanceof DexType) {
            onConstClass((DexType) item, false);
            return;
          }
          if (item instanceof DexMethodHandle) {
            onConstMethodHandle((DexMethodHandle) item);
            return;
          }
          if (item instanceof DexProto) {
            onConstMethodType((DexProto) item);
            return;
          }
          throw new Unimplemented();
        }
      case LirOpcodes.CONSTCLASS_IGNORE_COMPAT:
        {
          LirConstant item = getConstantItem(view.getNextConstantOperand());
          onConstClass((DexType) item, true);
          return;
        }
      case LirOpcodes.ICONST_M1:
      case LirOpcodes.ICONST_0:
      case LirOpcodes.ICONST_1:
      case LirOpcodes.ICONST_2:
      case LirOpcodes.ICONST_3:
      case LirOpcodes.ICONST_4:
      case LirOpcodes.ICONST_5:
        {
          int value = opcode - LirOpcodes.ICONST_0;
          onConstInt(value);
          return;
        }
      case LirOpcodes.ICONST:
        {
          int value = view.getNextIntegerOperand();
          onConstInt(value);
          return;
        }
      case LirOpcodes.FCONST_0:
      case LirOpcodes.FCONST_1:
      case LirOpcodes.FCONST_2:
        {
          float value = opcode - LirOpcodes.FCONST_0;
          onConstFloat(IntUtils.encodeFloat(value));
          return;
        }
      case LirOpcodes.FCONST:
        {
          int value = view.getNextIntegerOperand();
          onConstFloat(value);
          return;
        }
      case LirOpcodes.LCONST_0:
        {
          onConstLong(0);
          return;
        }
      case LirOpcodes.LCONST_1:
        {
          onConstLong(1);
          return;
        }
      case LirOpcodes.LCONST:
        {
          long value = view.getNextLongOperand();
          onConstLong(value);
          return;
        }
      case LirOpcodes.DCONST_0:
        {
          onConstDouble(LongUtils.encodeDouble(0));
          return;
        }
      case LirOpcodes.DCONST_1:
        {
          onConstDouble(LongUtils.encodeDouble(1));
          return;
        }
      case LirOpcodes.DCONST:
        {
          long value = view.getNextLongOperand();
          onConstDouble(value);
          return;
        }
      case LirOpcodes.IALOAD:
        {
          onArrayGetInternal(MemberType.INT, view);
          break;
        }
      case LirOpcodes.LALOAD:
        {
          onArrayGetInternal(MemberType.LONG, view);
          break;
        }
      case LirOpcodes.FALOAD:
        {
          onArrayGetInternal(MemberType.FLOAT, view);
          break;
        }
      case LirOpcodes.DALOAD:
        {
          onArrayGetInternal(MemberType.DOUBLE, view);
          break;
        }
      case LirOpcodes.AALOAD:
        {
          onArrayGetInternal(MemberType.OBJECT, view);
          break;
        }
      case LirOpcodes.BALOAD:
        {
          onArrayGetInternal(MemberType.BOOLEAN_OR_BYTE, view);
          break;
        }
      case LirOpcodes.CALOAD:
        {
          onArrayGetInternal(MemberType.CHAR, view);
          break;
        }
      case LirOpcodes.SALOAD:
        {
          onArrayGetInternal(MemberType.SHORT, view);
          break;
        }
      case LirOpcodes.IASTORE:
        {
          onArrayPutInternal(MemberType.INT, view);
          break;
        }
      case LirOpcodes.LASTORE:
        {
          onArrayPutInternal(MemberType.LONG, view);
          break;
        }
      case LirOpcodes.FASTORE:
        {
          onArrayPutInternal(MemberType.FLOAT, view);
          break;
        }

      case LirOpcodes.DASTORE:
        {
          onArrayPutInternal(MemberType.DOUBLE, view);
          break;
        }

      case LirOpcodes.AASTORE:
        {
          onArrayPutInternal(MemberType.OBJECT, view);
          break;
        }

      case LirOpcodes.BASTORE:
        {
          onArrayPutInternal(MemberType.BOOLEAN_OR_BYTE, view);
          break;
        }

      case LirOpcodes.CASTORE:
        {
          onArrayPutInternal(MemberType.CHAR, view);
          break;
        }

      case LirOpcodes.SASTORE:
        {
          onArrayPutInternal(MemberType.SHORT, view);
          break;
        }

      case LirOpcodes.IADD:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onAddInt(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.LADD:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onAddLong(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.FADD:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onAddFloat(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.DADD:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onAddDouble(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.ISUB:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onSubInt(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.LSUB:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onSubLong(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.FSUB:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onSubFloat(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.DSUB:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onSubDouble(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.IMUL:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onMulInt(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.LMUL:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onMulLong(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.FMUL:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onMulFloat(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.DMUL:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onMulDouble(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.IDIV:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onDivInt(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.LDIV:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onDivLong(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.FDIV:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onDivFloat(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.DDIV:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onDivDouble(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.IREM:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onRemInt(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.LREM:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onRemLong(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.FREM:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onRemFloat(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.DREM:
        {
          int leftValueIndex = getNextValueOperand(view);
          int rightValueIndex = getNextValueOperand(view);
          onRemDouble(leftValueIndex, rightValueIndex);
          return;
        }
      case LirOpcodes.INEG:
        {
          int value = getNextValueOperand(view);
          onNeg(NumericType.INT, value);
          return;
        }
      case LirOpcodes.LNEG:
        {
          int value = getNextValueOperand(view);
          onNeg(NumericType.LONG, value);
          return;
        }
      case LirOpcodes.FNEG:
        {
          int value = getNextValueOperand(view);
          onNeg(NumericType.FLOAT, value);
          return;
        }
      case LirOpcodes.DNEG:
        {
          int value = getNextValueOperand(view);
          onNeg(NumericType.DOUBLE, value);
          return;
        }
      case LirOpcodes.ISHL:
      case LirOpcodes.LSHL:
      case LirOpcodes.ISHR:
      case LirOpcodes.LSHR:
      case LirOpcodes.IUSHR:
      case LirOpcodes.LUSHR:
      case LirOpcodes.IAND:
      case LirOpcodes.LAND:
      case LirOpcodes.IOR:
      case LirOpcodes.LOR:
      case LirOpcodes.IXOR:
      case LirOpcodes.LXOR:
        {
          onLogicalBinopInternal(opcode, view);
          return;
        }
      case LirOpcodes.I2L:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.INT_TO_LONG, value);
          return;
        }
      case LirOpcodes.I2F:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.INT_TO_FLOAT, value);
          return;
        }
      case LirOpcodes.I2D:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.INT_TO_DOUBLE, value);
          return;
        }
      case LirOpcodes.L2I:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.LONG_TO_INT, value);
          return;
        }
      case LirOpcodes.L2F:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.LONG_TO_FLOAT, value);
          return;
        }
      case LirOpcodes.L2D:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.LONG_TO_DOUBLE, value);
          return;
        }
      case LirOpcodes.F2I:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.FLOAT_TO_INT, value);
          return;
        }
      case LirOpcodes.F2L:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.FLOAT_TO_LONG, value);
          return;
        }
      case LirOpcodes.F2D:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.FLOAT_TO_DOUBLE, value);
          return;
        }
      case LirOpcodes.D2I:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.DOUBLE_TO_INT, value);
          return;
        }
      case LirOpcodes.D2L:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.DOUBLE_TO_LONG, value);
          return;
        }
      case LirOpcodes.D2F:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.DOUBLE_TO_FLOAT, value);
          return;
        }
      case LirOpcodes.I2B:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.INT_TO_BYTE, value);
          return;
        }
      case LirOpcodes.I2C:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.INT_TO_CHAR, value);
          return;
        }
      case LirOpcodes.I2S:
        {
          int value = getNextValueOperand(view);
          onNumberConversion(NumberConversionType.INT_TO_SHORT, value);
          return;
        }
      case LirOpcodes.IFEQ:
        {
          onIfInternal(IfType.EQ, view);
          return;
        }
      case LirOpcodes.IFNE:
        {
          onIfInternal(IfType.NE, view);
          return;
        }
      case LirOpcodes.IFLT:
        {
          onIfInternal(IfType.LT, view);
          return;
        }
      case LirOpcodes.IFGE:
        {
          onIfInternal(IfType.GE, view);
          return;
        }
      case LirOpcodes.IFGT:
        {
          onIfInternal(IfType.GT, view);
          return;
        }
      case LirOpcodes.IFLE:
        {
          onIfInternal(IfType.LE, view);
          return;
        }
      case LirOpcodes.IFNULL:
        {
          onIfInternal(IfType.EQ, view);
          return;
        }
      case LirOpcodes.IFNONNULL:
        {
          onIfInternal(IfType.NE, view);
          return;
        }
      case LirOpcodes.IF_ICMPEQ:
        {
          onIfCmpInternal(IfType.EQ, view);
          return;
        }
      case LirOpcodes.IF_ICMPNE:
        {
          onIfCmpInternal(IfType.NE, view);
          return;
        }
      case LirOpcodes.IF_ICMPLT:
        {
          onIfCmpInternal(IfType.LT, view);
          return;
        }
      case LirOpcodes.IF_ICMPGE:
        {
          onIfCmpInternal(IfType.GE, view);
          return;
        }
      case LirOpcodes.IF_ICMPGT:
        {
          onIfCmpInternal(IfType.GT, view);
          return;
        }
      case LirOpcodes.IF_ICMPLE:
        {
          onIfCmpInternal(IfType.LE, view);
          return;
        }
      case LirOpcodes.IF_ACMPEQ:
        {
          onIfCmpInternal(IfType.EQ, view);
          return;
        }
      case LirOpcodes.IF_ACMPNE:
        {
          onIfCmpInternal(IfType.NE, view);
          return;
        }
      case LirOpcodes.GOTO:
        {
          int blockIndex = view.getNextBlockOperand();
          onGoto(blockIndex);
          return;
        }
      case LirOpcodes.TABLESWITCH:
        {
          IntSwitchPayload payload =
              (IntSwitchPayload) getConstantItem(view.getNextConstantOperand());
          int value = getNextValueOperand(view);
          onIntSwitch(value, payload);
          return;
        }
      case LirOpcodes.STRINGSWITCH:
        {
          StringSwitchPayload payload =
              (StringSwitchPayload) getConstantItem(view.getNextConstantOperand());
          int value = getNextValueOperand(view);
          onStringSwitch(value, payload);
          return;
        }
      case LirOpcodes.INVOKEDIRECT:
      case LirOpcodes.INVOKEDIRECT_ITF:
        {
          DexMethod target = getInvokeInstructionTarget(view);
          IntList arguments = getInvokeInstructionArguments(view);
          onInvokeDirect(target, arguments, opcode == LirOpcodes.INVOKEDIRECT_ITF);
          return;
        }
      case LirOpcodes.INVOKESUPER:
      case LirOpcodes.INVOKESUPER_ITF:
        {
          DexMethod target = getInvokeInstructionTarget(view);
          IntList arguments = getInvokeInstructionArguments(view);
          onInvokeSuper(target, arguments, opcode == LirOpcodes.INVOKESUPER_ITF);
          return;
        }
      case LirOpcodes.INVOKEVIRTUAL:
        {
          DexMethod target = getInvokeInstructionTarget(view);
          IntList arguments = getInvokeInstructionArguments(view);
          onInvokeVirtual(target, arguments);
          return;
        }
      case LirOpcodes.INVOKESTATIC:
      case LirOpcodes.INVOKESTATIC_ITF:
        {
          DexMethod target = getInvokeInstructionTarget(view);
          IntList arguments = getInvokeInstructionArguments(view);
          onInvokeStatic(target, arguments, opcode == LirOpcodes.INVOKESTATIC_ITF);
          return;
        }
      case LirOpcodes.INVOKEINTERFACE:
        {
          DexMethod target = getInvokeInstructionTarget(view);
          IntList arguments = getInvokeInstructionArguments(view);
          onInvokeInterface(target, arguments);
          return;
        }
      case LirOpcodes.INVOKEDYNAMIC:
        {
          DexCallSite callSite = (DexCallSite) getConstantItem(view.getNextConstantOperand());
          IntList arguments = getInvokeInstructionArguments(view);
          onInvokeCustom(callSite, arguments);
          return;
        }
      case LirOpcodes.INVOKEPOLYMORPHIC:
        {
          DexMethod target = getInvokeInstructionTarget(view);
          DexProto proto = (DexProto) getConstantItem(view.getNextConstantOperand());
          IntList arguments = getInvokeInstructionArguments(view);
          onInvokePolymorphic(target, proto, arguments);
          return;
        }
      case LirOpcodes.NEW:
        {
          LirConstant item = getConstantItem(view.getNextConstantOperand());
          if (item instanceof DexType) {
            onNewInstance((DexType) item);
            return;
          }
          throw new Unimplemented();
        }
      case LirOpcodes.GETSTATIC:
        {
          DexField field = (DexField) getConstantItem(view.getNextConstantOperand());
          onStaticGet(field);
          return;
        }
      case LirOpcodes.PUTSTATIC:
        {
          DexField field = (DexField) getConstantItem(view.getNextConstantOperand());
          int value = getNextValueOperand(view);
          onStaticPut(field, value);
          return;
        }
      case LirOpcodes.GETFIELD:
        {
          DexField field = (DexField) getConstantItem(view.getNextConstantOperand());
          int object = getNextValueOperand(view);
          onInstanceGet(field, object);
          return;
        }
      case LirOpcodes.PUTFIELD:
        {
          DexField field = (DexField) getConstantItem(view.getNextConstantOperand());
          int object = getNextValueOperand(view);
          int value = getNextValueOperand(view);
          onInstancePut(field, object, value);
          return;
        }
      case LirOpcodes.NEWARRAY:
        {
          DexType type = getNextDexTypeOperand(view);
          int size = getNextValueOperand(view);
          onNewArrayEmpty(type, size);
          return;
        }
      case LirOpcodes.ATHROW:
        {
          int exception = getNextValueOperand(view);
          onThrow(exception);
          return;
        }
      case LirOpcodes.RETURN:
        {
          onReturnVoid();
          return;
        }
      case LirOpcodes.ARETURN:
        {
          int value = getNextValueOperand(view);
          onReturn(value);
          return;
        }
      case LirOpcodes.ARRAYLENGTH:
        {
          onArrayLength(getNextValueOperand(view));
          return;
        }
      case LirOpcodes.ASSUMEINTRANGE:
        {
          onAssumeIntRange(
              getNextValueOperand(view),
              view.getNextIntegerOperand(),
              view.getNextIntegerOperand());
          return;
        }
      case LirOpcodes.ASSUMENONNULL:
        {
          onAssumeNonNull(getNextValueOperand(view));
          return;
        }
      case LirOpcodes.CHECKCAST:
        {
          DexType type = getNextDexTypeOperand(view);
          int value = getNextValueOperand(view);
          onCheckCast(type, value, false);
          return;
        }
      case LirOpcodes.CHECKCAST_IGNORE_COMPAT:
        {
          DexType type = getNextDexTypeOperand(view);
          int value = getNextValueOperand(view);
          onCheckCast(type, value, true);
          return;
        }
      case LirOpcodes.CHECKCAST_SAFE:
        {
          DexType type = getNextDexTypeOperand(view);
          int value = getNextValueOperand(view);
          onSafeCheckCast(type, value);
          return;
        }
      case LirOpcodes.INSTANCEOF:
        {
          DexType type = getNextDexTypeOperand(view);
          int value = getNextValueOperand(view);
          onInstanceOf(type, value);
          return;
        }
      case LirOpcodes.DEBUGPOS:
        {
          onDebugPosition();
          return;
        }
      case LirOpcodes.PHI:
        {
          if (!needsValueOperandLists()) {
            onPhi(IntLists.EMPTY_LIST);
            return;
          }
          IntList operands = new IntArrayList();
          while (view.hasMoreOperands()) {
            operands.add(getNextValueOperand(view));
          }
          onPhi(operands);
          return;
        }
      case LirOpcodes.FALLTHROUGH:
        {
          onFallthrough();
          return;
        }
      case LirOpcodes.MOVEEXCEPTION:
        {
          DexType type = getNextDexTypeOperand(view);
          onMoveException(type);
          return;
        }
      case LirOpcodes.MONITORENTER:
        {
          int value = getNextValueOperand(view);
          onMonitorEnter(value);
          return;
        }
      case LirOpcodes.MONITOREXIT:
        {
          int value = getNextValueOperand(view);
          onMonitorExit(value);
          return;
        }
      case LirOpcodes.DEBUGLOCALWRITE:
        {
          int srcIndex = getNextValueOperand(view);
          onDebugLocalWrite(srcIndex);
          return;
        }
      case LirOpcodes.DEBUGLOCALREAD:
        {
          onDebugLocalRead();
          return;
        }
      case LirOpcodes.MULTIANEWARRAY:
        {
          DexType type = getNextDexTypeOperand(view);
          IntList arguments = getInvokeInstructionArguments(view);
          onInvokeMultiNewArray(type, arguments);
          return;
        }
      case LirOpcodes.NEWARRAYFILLED:
        {
          DexType type = getNextDexTypeOperand(view);
          IntList arguments = getInvokeInstructionArguments(view);
          onNewArrayFilled(type, arguments);
          return;
        }
      case LirOpcodes.NEWARRAYFILLEDDATA:
        {
          FillArrayPayload payload =
              (FillArrayPayload) getConstantItem(view.getNextConstantOperand());
          int src = getNextValueOperand(view);
          onNewArrayFilledData(payload.element_width, payload.size, payload.data, src);
          return;
        }
      case LirOpcodes.LCMP:
      case LirOpcodes.FCMPL:
      case LirOpcodes.FCMPG:
      case LirOpcodes.DCMPL:
      case LirOpcodes.DCMPG:
        {
          int leftValue = getNextValueOperand(view);
          int rightValue = getNextValueOperand(view);
          onCmpInstruction(opcode, leftValue, rightValue);
          return;
        }
      case LirOpcodes.ITEMBASEDCONSTSTRING:
        {
          DexReference item = (DexReference) getConstantItem(view.getNextConstantOperand());
          NameComputationPayload payload =
              (NameComputationPayload) getConstantItem(view.getNextConstantOperand());
          onDexItemBasedConstString(item, payload.nameComputationInfo);
          return;
        }
      case LirOpcodes.NEWUNBOXEDENUMINSTANCE:
        {
          DexType type = getNextDexTypeOperand(view);
          int ordinal = view.getNextIntegerOperand();
          onNewUnboxedEnumInstance(type, ordinal);
          return;
        }
      case LirOpcodes.INOT:
      case LirOpcodes.LNOT:
        {
          int value = getNextValueOperand(view);
          onNot(opcode == LirOpcodes.INOT ? NumericType.INT : NumericType.LONG, value);
          return;
        }
      case LirOpcodes.INITCLASS:
        {
          DexType clazz = getNextDexTypeOperand(view);
          onInitClass(clazz);
          return;
        }
      case LirOpcodes.RECORDFIELDVALUES:
        {
          RecordFieldValuesPayload payload =
              (RecordFieldValuesPayload) getConstantItem(view.getNextConstantOperand());
          IntList values = getInvokeInstructionArguments(view);
          onRecordFieldValues(payload.fields, values);
          return;
        }
      case LirOpcodes.RESOURCENUMBER:
        {
          int value = view.getNextIntegerOperand();
          onConstResourceNumber(value);
          return;
        }
      case LirOpcodes.ORIGINALFIELDWITNESS:
        {
          OriginalFieldWitness witness =
              (OriginalFieldWitness) getConstantItem(view.getNextConstantOperand());
          int value = getNextValueOperand(view);
          onOriginalFieldWitness(witness, value);
          return;
        }
      case LirOpcodes.STORESTOREFENCE:
        {
          int value = getNextValueOperand(view);
          onStoreStoreFence(value);
          return;
        }
      case LirOpcodes.OUTLINEMARKER:
        {
          Outline outline = (Outline) getConstantItem(view.getNextConstantOperand());
          IntList arguments = getInvokeInstructionArguments(view);
          onOutlineMarker(outline, arguments);
          return;
        }
      case LirOpcodes.STRINGCONCAT:
        {
          StringConcatPayload payload =
              (StringConcatPayload) getConstantItem(view.getNextConstantOperand());
          IntList arguments = getInvokeInstructionArguments(view);
          onStringConcat(payload.argTypes, payload.argConstants, arguments);
          return;
        }
      default:
        throw new Unimplemented("No dispatch for opcode " + LirOpcodes.toString(opcode));
    }
  }

  private DexMethod getInvokeInstructionTarget(LirInstructionView view) {
    return (DexMethod) getConstantItem(view.getNextConstantOperand());
  }

  @SuppressWarnings("MixedMutabilityReturnType")
  private IntList getInvokeInstructionArguments(LirInstructionView view) {
    if (!needsValueOperandLists()) {
      return IntLists.EMPTY_LIST;
    }
    IntList arguments = new IntArrayList();
    while (view.hasMoreOperands()) {
      arguments.add(getNextValueOperand(view));
    }
    return arguments;
  }
}
