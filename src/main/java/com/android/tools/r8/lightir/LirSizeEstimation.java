// Copyright (c) 2023, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.lightir;

import com.android.tools.r8.dex.code.DexAget;
import com.android.tools.r8.dex.code.DexAput;
import com.android.tools.r8.dex.code.DexBase1Format;
import com.android.tools.r8.dex.code.DexBase2Format;
import com.android.tools.r8.dex.code.DexBase3Format;
import com.android.tools.r8.dex.code.DexBase4Format;
import com.android.tools.r8.dex.code.DexCheckCast;
import com.android.tools.r8.dex.code.DexConst4;
import com.android.tools.r8.dex.code.DexConstClass;
import com.android.tools.r8.dex.code.DexConstHigh16;
import com.android.tools.r8.dex.code.DexConstString;
import com.android.tools.r8.dex.code.DexConstWide16;
import com.android.tools.r8.dex.code.DexConstWideHigh16;
import com.android.tools.r8.dex.code.DexFillArrayData;
import com.android.tools.r8.dex.code.DexFilledNewArray;
import com.android.tools.r8.dex.code.DexGoto;
import com.android.tools.r8.dex.code.DexIfEq;
import com.android.tools.r8.dex.code.DexInstanceOf;
import com.android.tools.r8.dex.code.DexInvokeCustom;
import com.android.tools.r8.dex.code.DexInvokeDirect;
import com.android.tools.r8.dex.code.DexInvokeStatic;
import com.android.tools.r8.dex.code.DexInvokeVirtual;
import com.android.tools.r8.dex.code.DexMoveResult;
import com.android.tools.r8.dex.code.DexMoveResultObject;
import com.android.tools.r8.dex.code.DexNewArray;
import com.android.tools.r8.dex.code.DexNewInstance;
import com.android.tools.r8.dex.code.DexPackedSwitch;
import com.android.tools.r8.dex.code.DexSget;
import com.android.tools.r8.graph.DexCallSite;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexProto;
import com.android.tools.r8.ir.code.ConstNumber;
import com.android.tools.r8.ir.code.IntSwitch;
import com.android.tools.r8.ir.code.ValueType;
import com.android.tools.r8.ir.optimize.enums.EnumUnboxer;
import com.android.tools.r8.lightir.LirBuilder.FillArrayPayload;
import com.android.tools.r8.lightir.LirBuilder.IntSwitchPayload;
import com.android.tools.r8.lightir.LirBuilder.StringConcatPayload;
import com.android.tools.r8.lightir.LirBuilder.StringSwitchPayload;
import com.android.tools.r8.utils.InternalOutputMode;
import com.android.tools.r8.utils.internal.exceptions.Unreachable;
import java.util.BitSet;

/** DEX code size estimator (in 16-bit code units) for {@link LirCode}. */
public final class LirSizeEstimation implements LirOpcodes {

  // Minimum case count for StringSwitchRemover to lower via hash+id switches instead of if-chain.
  private static final int STRING_SWITCH_HASH_MIN_CASES = 3;

  private LirSizeEstimation() {}

  public static int estimateSizeForInliningIfLessThanOrEquals(LirCode code, int threshold) {
    int sizeEstimate = 0;
    int instructionIndex = 0;
    // Lazily track non-void invokes/filled-new-array whose out-value has not yet been observed in
    // a use, keyed by defining instruction index.
    BitSet pendingMoveResult = null;
    // Lazily track forward value references in loop-header PHIs (back-edges) before the defining
    // instruction is visited.
    BitSet phiForwardUse = null;

    for (LirInstructionView view : code) {
      int opcode = view.getOpcode();
      int insnSize;
      boolean hasNonVoidResult = false;
      boolean hasInValues = true;

      switch (opcode) {
        case TABLESWITCH:
          insnSize = estimateIntSwitchSize(code, view);
          break;

        case STRINGSWITCH:
          insnSize = estimateStringSwitchSize(code, view);
          break;

        case NEWARRAYFILLEDDATA:
          insnSize = estimateFillArrayDataSize(code, view);
          break;

        case STRINGCONCAT:
          insnSize = estimateStringConcatSize(code, view);
          break;

        case FCONST_1:
        case FCONST_2:
          insnSize = DexConstHigh16.SIZE;
          hasInValues = false;
          break;

        case LCONST_0:
        case LCONST_1:
        case DCONST_0:
          insnSize = DexConstWide16.SIZE;
          hasInValues = false;
          break;

        case DCONST_1:
          insnSize = DexConstWideHigh16.SIZE;
          hasInValues = false;
          break;

        case ICONST:
          insnSize =
              ConstNumber.estimatedSize(
                  InternalOutputMode.DexIndexed, ValueType.INT, view.getNextIntegerOperand());
          hasInValues = false;
          break;

        case FCONST:
          insnSize =
              ConstNumber.estimatedSize(
                  InternalOutputMode.DexIndexed, ValueType.FLOAT, view.getNextIntegerOperand());
          hasInValues = false;
          break;

        case LCONST:
          insnSize =
              ConstNumber.estimatedSize(
                  InternalOutputMode.DexIndexed, ValueType.LONG, view.getNextLongOperand());
          hasInValues = false;
          break;

        case DCONST:
          insnSize =
              ConstNumber.estimatedSize(
                  InternalOutputMode.DexIndexed, ValueType.DOUBLE, view.getNextLongOperand());
          hasInValues = false;
          break;

        case RESOURCENUMBER:
          insnSize =
              ConstNumber.estimatedSize(
                  InternalOutputMode.DexIndexed, ValueType.INT, view.getNextIntegerOperand());
          hasInValues = false;
          break;

        case NEWUNBOXEDENUMINSTANCE:
          view.getNextConstantOperand();
          insnSize =
              ConstNumber.estimatedSize(
                  InternalOutputMode.DexIndexed,
                  ValueType.INT,
                  EnumUnboxer.ordinalToUnboxedInt(view.getNextIntegerOperand()));
          hasInValues = false;
          break;

        case LDC:
        case ITEMBASEDCONSTSTRING:
          insnSize = DexConstString.SIZE;
          hasInValues = false;
          break;

        case CONSTCLASS_IGNORE_COMPAT:
          insnSize = DexConstClass.SIZE;
          hasInValues = false;
          break;

        case IALOAD:
        case LALOAD:
        case FALOAD:
        case DALOAD:
        case AALOAD:
        case BALOAD:
        case CALOAD:
        case SALOAD:
          insnSize = DexAget.SIZE;
          break;

        case IASTORE:
        case LASTORE:
        case FASTORE:
        case DASTORE:
        case AASTORE:
        case BASTORE:
        case CASTORE:
        case SASTORE:
          insnSize = DexAput.SIZE;
          break;

        case IADD:
        case LADD:
        case FADD:
        case DADD:
        case ISUB:
        case LSUB:
        case FSUB:
        case DSUB:
        case IMUL:
        case LMUL:
        case FMUL:
        case DMUL:
        case IDIV:
        case LDIV:
        case FDIV:
        case DDIV:
        case IREM:
        case LREM:
        case FREM:
        case DREM:
        case ISHL:
        case LSHL:
        case ISHR:
        case LSHR:
        case IUSHR:
        case LUSHR:
        case IAND:
        case LAND:
        case IOR:
        case LOR:
        case IXOR:
        case LXOR:
        case LCMP:
        case FCMPL:
        case FCMPG:
        case DCMPL:
        case DCMPG:
          insnSize = DexBase2Format.SIZE;
          break;

        case INEG:
        case LNEG:
        case FNEG:
        case DNEG:
        case I2L:
        case I2F:
        case I2D:
        case L2I:
        case L2F:
        case L2D:
        case F2I:
        case F2L:
        case F2D:
        case D2I:
        case D2L:
        case D2F:
        case I2B:
        case I2C:
        case I2S:
        case INOT:
        case LNOT:
        case ARETURN:
        case ARRAYLENGTH:
        case ATHROW:
        case MONITORENTER:
        case MONITOREXIT:
        case PHI:
        case DEBUGLOCALWRITE:
          insnSize = DexBase1Format.SIZE;
          break;

        case ACONST_NULL:
        case ICONST_M1:
        case ICONST_0:
        case ICONST_1:
        case ICONST_2:
        case ICONST_3:
        case ICONST_4:
        case ICONST_5:
        case FCONST_0:
        case GOTO:
        case RETURN:
        case MOVEEXCEPTION:
          insnSize = DexBase1Format.SIZE;
          hasInValues = false;
          break;

        case IFEQ:
        case IFNE:
        case IFLT:
        case IFGE:
        case IFGT:
        case IFLE:
        case IF_ICMPEQ:
        case IF_ICMPNE:
        case IF_ICMPLT:
        case IF_ICMPGE:
        case IF_ICMPGT:
        case IF_ICMPLE:
        case IF_ACMPEQ:
        case IF_ACMPNE:
        case IFNULL:
        case IFNONNULL:
          view.getNextBlockOperand();
          insnSize = DexBase2Format.SIZE;
          break;

        case GETSTATIC:
          insnSize = DexBase2Format.SIZE;
          hasInValues = false;
          break;

        case PUTSTATIC:
        case GETFIELD:
        case PUTFIELD:
          view.getNextConstantOperand();
          insnSize = DexBase2Format.SIZE;
          break;

        case INVOKEVIRTUAL:
        case INVOKESPECIAL:
        case INVOKESTATIC:
        case INVOKEINTERFACE:
        case INVOKESTATIC_ITF:
        case INVOKEDIRECT:
        case INVOKEDIRECT_ITF:
        case INVOKESUPER:
        case INVOKESUPER_ITF:
          {
            DexMethod target = (DexMethod) code.getConstantItem(view.getNextConstantOperand());
            hasNonVoidResult = !target.getReturnType().isVoidType();
            insnSize = DexBase3Format.SIZE;
            break;
          }

        case INVOKEDYNAMIC:
          {
            DexCallSite callSite =
                (DexCallSite) code.getConstantItem(view.getNextConstantOperand());
            hasNonVoidResult = !callSite.methodProto.returnType.isVoidType();
            insnSize = DexInvokeCustom.SIZE;
            break;
          }

        case INVOKEPOLYMORPHIC:
          {
            view.getNextConstantOperand();
            DexProto proto = (DexProto) code.getConstantItem(view.getNextConstantOperand());
            hasNonVoidResult = !proto.returnType.isVoidType();
            insnSize = DexBase4Format.SIZE;
            break;
          }

        case NEW:
          insnSize = DexNewInstance.SIZE;
          hasInValues = false;
          break;

        case NEWARRAY:
          view.getNextConstantOperand();
          insnSize = DexNewArray.SIZE;
          break;

        case MULTIANEWARRAY:
          view.getNextConstantOperand();
          insnSize = DexFilledNewArray.SIZE;
          break;

        case NEWARRAYFILLED:
          view.getNextConstantOperand();
          hasNonVoidResult = true;
          insnSize = DexFilledNewArray.SIZE;
          break;

        case CHECKCAST:
        case CHECKCAST_SAFE:
        case CHECKCAST_IGNORE_COMPAT:
          view.getNextConstantOperand();
          insnSize = DexCheckCast.SIZE;
          break;

        case INSTANCEOF:
          view.getNextConstantOperand();
          insnSize = DexInstanceOf.SIZE;
          break;

        case RECORDFIELDVALUES:
          view.getNextConstantOperand();
          // Rewritten to new-array in DEX.
          insnSize = DexNewArray.SIZE;
          break;

        case ORIGINALFIELDWITNESS:
        case OUTLINEMARKER:
          view.getNextConstantOperand();
          insnSize = 0;
          break;

        case DEBUGPOS:
        case FALLTHROUGH:
        case DEBUGLOCALREAD:
          insnSize = 0;
          hasInValues = false;
          break;

        case ASSUMENONNULL:
        case ASSUMEINTRANGE:
          // ASSUMEINTRANGE has [value, minInclusive, maxInclusive]; only the first is a value ref.
          insnSize = 0;
          break;

        case INITCLASS:
          insnSize = DexSget.SIZE;
          hasInValues = false;
          break;

        case STORESTOREFENCE:
          insnSize = DexBase3Format.SIZE;
          break;

        default:
          throw new Unreachable("Unexpected LIR opcode: " + opcode);
      }

      sizeEstimate += insnSize;
      if (sizeEstimate > threshold) {
        return -1;
      }

      // In DEX, an invoke or filled-new-array only emits a move-result* (+1 code unit) if its
      // return value is used. Because LIR does not represent move-result explicitly or store
      // use-lists, scan the current instruction's value operands to charge move-result on the
      // first observed use of any pending result (and record forward references from PHIs).
      boolean needValueScan =
          hasInValues
              && ((pendingMoveResult != null && !pendingMoveResult.isEmpty()) || opcode == PHI);
      if (needValueScan) {
        int remaining = opcode == ASSUMEINTRANGE ? 1 : Integer.MAX_VALUE;
        while (remaining-- > 0 && view.hasMoreOperands()) {
          int encodedValueIndex = view.getNextValueOperand();
          int definingInstructionIndex = instructionIndex - encodedValueIndex;
          if (definingInstructionIndex < 0) {
            // LIR encodes value operands relative to (argumentCount + instructionIndex), so
            // (instructionIndex - encodedValueIndex) equals (defValueIndex - argumentCount).
            // A negative index refers to a method parameter rather than an instruction result and
            // cannot correspond to a pending move-result.
            continue;
          }
          if (pendingMoveResult != null && pendingMoveResult.get(definingInstructionIndex)) {
            pendingMoveResult.clear(definingInstructionIndex);
            sizeEstimate += DexMoveResult.SIZE;
            if (sizeEstimate > threshold) {
              return -1;
            }
          } else if (opcode == PHI && definingInstructionIndex > instructionIndex) {
            // A PHI at a loop header can reference a value defined later in the instruction stream
            // (along a back-edge). Record definingInstructionIndex so that when we later visit it,
            // if it produces a non-void result we immediately charge move-result instead of
            // waiting for a subsequent use.
            if (phiForwardUse == null) {
              phiForwardUse = new BitSet();
            }
            phiForwardUse.set(definingInstructionIndex);
          }
        }
      }

      if (hasNonVoidResult) {
        if (phiForwardUse != null && phiForwardUse.get(instructionIndex)) {
          phiForwardUse.clear(instructionIndex);
          sizeEstimate += DexMoveResult.SIZE;
          if (sizeEstimate > threshold) {
            return -1;
          }
        } else {
          if (pendingMoveResult == null) {
            pendingMoveResult = new BitSet();
          }
          pendingMoveResult.set(instructionIndex);
        }
      }

      instructionIndex++;
    }

    return sizeEstimate;
  }

  private static int estimateIntSwitchSize(LirCode code, LirInstructionView view) {
    IntSwitchPayload payload =
        (IntSwitchPayload) code.getConstantItem(view.getNextConstantOperand());
    return (int) IntSwitch.estimatedSize(InternalOutputMode.DexIndexed, payload.keys);
  }

  private static int estimateStringSwitchSize(LirCode code, LirInstructionView view) {
    StringSwitchPayload payload =
        (StringSwitchPayload) code.getConstantItem(view.getNextConstantOperand());
    int cases = payload.keys.length;
    if (cases < STRING_SWITCH_HASH_MIN_CASES) {
      return cases
          * (DexConstString.SIZE + DexInvokeVirtual.SIZE + DexMoveResult.SIZE + DexIfEq.SIZE);
    }
    // Lowered to hashCode(), sparse switch on hashes, per-case equals chain, and dense id switch.
    int hashSwitchSize = DexBase3Format.SIZE + 2 + (4 * cases);
    int idSwitchSize = DexPackedSwitch.SIZE + 4 + (2 * cases);
    int caseChecksSize =
        cases
            * (DexConstString.SIZE
                + DexInvokeVirtual.SIZE
                + DexMoveResult.SIZE
                + DexIfEq.SIZE
                + DexConst4.SIZE
                + DexGoto.SIZE);
    return DexInvokeVirtual.SIZE
        + DexMoveResult.SIZE
        + hashSwitchSize
        + caseChecksSize
        + idSwitchSize;
  }

  private static int estimateFillArrayDataSize(LirCode code, LirInstructionView view) {
    FillArrayPayload payload =
        (FillArrayPayload) code.getConstantItem(view.getNextConstantOperand());
    // DexFillArrayDataPayload.getSize() is 4 + data.length.
    return DexFillArrayData.SIZE + 4 + payload.data.length;
  }

  private static int estimateStringConcatSize(LirCode code, LirInstructionView view) {
    StringConcatPayload payload =
        (StringConcatPayload) code.getConstantItem(view.getNextConstantOperand());
    int numArgs = payload.argTypes.length;
    int numConstants = 0;
    for (int i = 0, len = payload.argConstants.size(); i < len; i++) {
      if (payload.argConstants.get(i) != null) {
        numConstants++;
      }
    }
    if (numArgs == 0) {
      return DexConstString.SIZE;
    }
    if (numArgs == 1) {
      return numConstants == 1
          ? DexConstString.SIZE
          : DexInvokeStatic.SIZE + DexMoveResultObject.SIZE;
    }
    boolean firstIsConstant = payload.argConstants.get(0) != null;
    int appends = numArgs - (firstIsConstant ? 1 : 0);
    return DexNewInstance.SIZE
        + DexInvokeDirect.SIZE
        + numConstants * DexConstString.SIZE
        + (appends + 1) * DexInvokeVirtual.SIZE
        + DexMoveResultObject.SIZE;
  }
}
