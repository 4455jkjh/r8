// Copyright (c) 2024, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.optimize.argumentpropagation.computation;

import static com.android.tools.r8.ir.code.Opcodes.AND;
import static com.android.tools.r8.ir.code.Opcodes.ARGUMENT;
import static com.android.tools.r8.ir.code.Opcodes.CONST_NUMBER;
import static com.android.tools.r8.ir.code.Opcodes.IF;
import static com.android.tools.r8.ir.code.Opcodes.INSTANCE_GET;
import static com.android.tools.r8.ir.code.Opcodes.INVOKE_STATIC;
import static com.android.tools.r8.ir.code.Opcodes.OR;
import static com.android.tools.r8.ir.code.Opcodes.SHL;
import static com.android.tools.r8.ir.code.Opcodes.SHR;
import static com.android.tools.r8.ir.code.Opcodes.USHR;

import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexClassAndMethod;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.MethodResolutionResult.SingleResolutionResult;
import com.android.tools.r8.graph.ProgramField;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.ir.analysis.path.PathConstraintSupplier;
import com.android.tools.r8.ir.analysis.path.state.ConcretePathConstraintAnalysisState;
import com.android.tools.r8.ir.code.And;
import com.android.tools.r8.ir.code.Argument;
import com.android.tools.r8.ir.code.BasicBlock;
import com.android.tools.r8.ir.code.ConstNumber;
import com.android.tools.r8.ir.code.IRCode;
import com.android.tools.r8.ir.code.If;
import com.android.tools.r8.ir.code.InstanceGet;
import com.android.tools.r8.ir.code.Instruction;
import com.android.tools.r8.ir.code.InvokeStatic;
import com.android.tools.r8.ir.code.Or;
import com.android.tools.r8.ir.code.Phi;
import com.android.tools.r8.ir.code.Shl;
import com.android.tools.r8.ir.code.Shr;
import com.android.tools.r8.ir.code.Ushr;
import com.android.tools.r8.optimize.argumentpropagation.codescanner.FieldValueFactory;
import com.android.tools.r8.optimize.argumentpropagation.codescanner.MethodParameterFactory;
import com.android.tools.r8.optimize.compose.ComputationTreeUnopUpdateChangedFlagsNode;
import com.android.tools.r8.shaking.AppInfoWithLiveness;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Set;

/**
 * Similar to {@link DefaultComputationTreeBuilder} except that this also has support for
 * int-valued, non-cyclic phis and logical OR/shift instructions.
 */
public class ComposableComputationTreeBuilder extends ComputationTreeBuilder {

  private final PathConstraintSupplier pathConstraintSupplier;

  private final Set<Phi> seenPhis = new ReferenceOpenHashSet<>();

  public ComposableComputationTreeBuilder(
      AppView<AppInfoWithLiveness> appView,
      IRCode code,
      ProgramMethod method,
      FieldValueFactory fieldValueFactory,
      MethodParameterFactory methodParameterFactory,
      PathConstraintSupplier pathConstraintSupplier) {
    super(appView, code, method, fieldValueFactory, methodParameterFactory);
    this.pathConstraintSupplier = pathConstraintSupplier;
  }

  @Override
  ComputationTreeNode buildComputationTree(Instruction instruction) {
    switch (instruction.opcode()) {
      case AND:
        {
          And and = instruction.asAnd();
          if (and.getOutType().isInt()) {
            ComputationTreeNode left = getOrBuildComputationTree(and.leftValue());
            ComputationTreeNode right = getOrBuildComputationTree(and.rightValue());
            ComputationTreeNode result =
                ComputationTreeLogicalBinopAndNode.create(appView, left, right);
            if (!result.isUnknown()) {
              return result;
            }
          }
          break;
        }
      case ARGUMENT:
        {
          Argument argument = instruction.asArgument();
          if (argument.getOutType().isInt()) {
            return methodParameterFactory.create(method, argument.getIndex());
          }
          break;
        }
      case CONST_NUMBER:
        {
          ConstNumber constNumber = instruction.asConstNumber();
          if (constNumber.getOutType().isInt()) {
            return constNumber.getAbstractValue(factory());
          }
          break;
        }
      case IF:
        {
          If theIf = instruction.asIf();
          if (theIf.isZeroTest()) {
            ComputationTreeNode operand = getOrBuildComputationTree(theIf.lhs());
            return ComputationTreeUnopCompareNode.create(appView, operand, theIf.getType());
          }
          break;
        }
      case INSTANCE_GET:
        {
          InstanceGet instanceGet = instruction.asInstanceGet();
          DexField reference = instanceGet.getField();
          if (instanceGet.object().isThis() && reference.getType().isIntType()) {
            ProgramField field = instanceGet.resolveField(appView, method).getProgramField();
            if (field != null) {
              return fieldValueFactory.create(field);
            }
          }
          break;
        }
      case INVOKE_STATIC:
        {
          InvokeStatic invoke = instruction.asInvokeStatic();
          DexMethod reference = invoke.getInvokedMethod();
          if (reference.getArity() != 1
              || !reference.getParameter(0).isIntType()
              || !reference.getReturnType().isIntType()) {
            break;
          }
          SingleResolutionResult<?> resolutionResult =
              invoke.resolveMethod(appView, method).asSingleResolution();
          if (resolutionResult == null) {
            break;
          }
          DexClassAndMethod singleTarget =
              resolutionResult
                  .lookupDispatchTarget(appView, invoke, method)
                  .getSingleDispatchTarget();
          if (singleTarget == null) {
            break;
          }
          if (!singleTarget.getOptimizationInfo().getAbstractFunction().isUpdateChangedFlags()) {
            break;
          }
          ComputationTreeNode operand = getOrBuildComputationTree(invoke.getFirstArgument());
          return ComputationTreeUnopUpdateChangedFlagsNode.create(appView, operand);
        }
      case OR:
        {
          Or or = instruction.asOr();
          if (or.getOutType().isInt()) {
            ComputationTreeNode left = getOrBuildComputationTree(or.leftValue());
            ComputationTreeNode right = getOrBuildComputationTree(or.rightValue());
            ComputationTreeNode result =
                ComputationTreeLogicalBinopOrNode.create(appView, left, right);
            if (!result.isUnknown()) {
              return result;
            }
          }
          break;
        }
      case SHL:
        {
          Shl shl = instruction.asShl();
          if (shl.getOutType().isInt()) {
            ComputationTreeNode left = getOrBuildComputationTree(shl.leftValue());
            ComputationTreeNode right = getOrBuildComputationTree(shl.rightValue());
            ComputationTreeNode result =
                ComputationTreeLogicalBinopShlNode.create(appView, left, right);
            if (!result.isUnknown()) {
              return result;
            }
          }
          break;
        }
      case SHR:
        {
          Shr shr = instruction.asShr();
          if (shr.getOutType().isInt()) {
            ComputationTreeNode left = getOrBuildComputationTree(shr.leftValue());
            ComputationTreeNode right = getOrBuildComputationTree(shr.rightValue());
            ComputationTreeNode result =
                ComputationTreeLogicalBinopShrNode.create(appView, left, right);
            if (!result.isUnknown()) {
              return result;
            }
          }
          break;
        }
      case USHR:
        {
          Ushr ushr = instruction.asUshr();
          if (ushr.getOutType().isInt()) {
            ComputationTreeNode left = getOrBuildComputationTree(ushr.leftValue());
            ComputationTreeNode right = getOrBuildComputationTree(ushr.rightValue());
            ComputationTreeNode result =
                ComputationTreeLogicalBinopUshrNode.create(appView, left, right);
            if (!result.isUnknown()) {
              return result;
            }
          }
          break;
        }
      default:
        break;
    }
    if (instruction.hasOutValue() && instruction.outValue().knownToBeBoolean()) {
      return factory().createDefiniteBitsBooleanNumberValue();
    }
    return unknown();
  }

  @Override
  ComputationTreeNode buildComputationTree(Phi phi) {
    if (!seenPhis.add(phi) || phi.getOperands().size() != 2 || !phi.getType().isInt()) {
      if (phi.knownToBeBoolean()) {
        return factory().createDefiniteBitsBooleanNumberValue();
      }
      return unknown();
    }
    ComputationTreeNode left = getOrBuildComputationTree(phi.getOperand(0));
    ComputationTreeNode right = getOrBuildComputationTree(phi.getOperand(1));
    if (left.isUnknown() && right.isUnknown()) {
      return unknown();
    }
    BasicBlock block = phi.getBlock();
    ConcretePathConstraintAnalysisState leftPredecessorPathConstraint =
        pathConstraintSupplier.getPathConstraint(block.getPredecessor(0)).asConcreteState();
    ConcretePathConstraintAnalysisState rightPredecessorPathConstraint =
        pathConstraintSupplier.getPathConstraint(block.getPredecessor(1)).asConcreteState();
    if (leftPredecessorPathConstraint == null || rightPredecessorPathConstraint == null) {
      return ComputationTreeLogicalBinopIntPhiNode.create(appView, unknown(), left, right);
    }
    ComputationTreeNode condition =
        leftPredecessorPathConstraint.getDifferentiatingPathConstraint(
            rightPredecessorPathConstraint);
    return !condition.isUnknown() && leftPredecessorPathConstraint.isNegated(condition)
        ? ComputationTreeLogicalBinopIntPhiNode.create(appView, condition, right, left)
        : ComputationTreeLogicalBinopIntPhiNode.create(appView, condition, left, right);
  }
}
