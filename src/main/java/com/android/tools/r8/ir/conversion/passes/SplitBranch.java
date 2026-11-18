// Copyright (c) 2023, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.conversion.passes;

import com.android.tools.r8.graph.AppInfo;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.ir.code.BasicBlock;
import com.android.tools.r8.ir.code.Goto;
import com.android.tools.r8.ir.code.IRCode;
import com.android.tools.r8.ir.code.If;
import com.android.tools.r8.ir.code.Instruction;
import com.android.tools.r8.ir.code.Phi;
import com.android.tools.r8.ir.code.Value;
import com.android.tools.r8.ir.conversion.MethodProcessor;
import com.android.tools.r8.ir.conversion.passes.result.CodeRewriterResult;
import com.android.tools.r8.ir.optimize.AffectedValues;
import com.android.tools.r8.utils.internal.ListUtils;
import com.android.tools.r8.utils.internal.collections.WorkList;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class SplitBranch extends CodeRewriterPass<AppInfo> {

  public SplitBranch(AppView<?> appView) {
    super(appView);
  }

  @Override
  protected String getRewriterId() {
    return "SplitBranch";
  }

  @Override
  protected boolean shouldRewriteCode(IRCode code, MethodProcessor methodProcessor) {
    // This is relevant only if there is a diamond followed by an if which is a minimum of 6 blocks.
    return code.metadata().mayHaveIf() && code.getBlocks().size() >= 6;
  }

  /**
   * Simplify Boolean branches for example: <code> boolean b = i == j; if (b) { ... } else { ... }
   * </code> ends up first creating a branch for the boolean b, then a second branch on b. D8/R8
   * rewrites to: <code> if (i == j) { ... } else { ... }
   * </code> More complex control flow are also supported to some extent, including cases where the
   * input of the second branch comes from a set of dependent phis, and a subset of the inputs are
   * known boolean values.
   */
  @Override
  protected CodeRewriterResult rewriteCode(IRCode code) {
    List<BasicBlock> candidates = computeCandidates(code);
    if (candidates.isEmpty()) {
      return CodeRewriterResult.NO_CHANGE;
    }
    Map<Goto, BasicBlock> newTargets = new LinkedHashMap<>();
    boolean hasPartialRewrite = collectGotosToRetarget(candidates, newTargets);
    if (newTargets.isEmpty()) {
      return CodeRewriterResult.NO_CHANGE;
    }
    retargetGotos(newTargets);
    AffectedValues affectedValues = code.removeUnreachableBlocks();
    code.removeAllDeadAndTrivialPhis(affectedValues);
    affectedValues.narrowingWithAssumeRemoval(appView, code);
    if (hasPartialRewrite) {
      code.splitCriticalEdges();
    }
    code.removeRedundantBlocks();
    return CodeRewriterResult.HAS_CHANGED;
  }

  private void retargetGotos(Map<Goto, BasicBlock> newTargets) {
    newTargets.forEach(
        (goTo, newTarget) -> {
          BasicBlock initialTarget = goTo.getTarget();
          for (Phi phi : initialTarget.getPhis()) {
            int index = initialTarget.getPredecessors().indexOf(goTo.getBlock());
            phi.removeOperand(index);
          }
          goTo.setTarget(newTarget);
        });
  }

  // Populates `newTargets` with gotos to retarget, and returns true if any If block is only
  // partially retargeted.
  @SuppressWarnings("ReferenceEquality")
  private boolean collectGotosToRetarget(
      List<BasicBlock> candidates, Map<Goto, BasicBlock> newTargets) {
    boolean hasPartialRewrite = false;
    candidateLoop:
    for (BasicBlock block : candidates) {
      // We need to verify any instruction in between the if and the chain of phis is empty or just
      // a constant used in the If instruction (we could duplicate instruction, but the common case
      // is empty).
      // Then we can redirect any known value. This can lead to dead code.
      If theIf = block.exit().asIf();
      Phi initialPhi = nonConstNumberOperand(theIf).asPhi();
      Set<Phi> allowedPhis = getAllowedPhis(initialPhi);
      Set<Phi> foundPhis = new LinkedHashSet<>();
      WorkList.newIdentityWorkList(block)
          .process(
              (current, workList) -> {
                if (current.getInstructions().size() > 1) {
                  // We allow a single instruction, which is the constant used exclusively in the
                  // if. This is run before constant canonicalization.
                  if (theIf.isZeroTest()
                      || current.getInstructions().size() != 2
                      || !isConstNumber(current.entry())) {
                    return;
                  }
                  Value value = current.entry().outValue();
                  if (value.hasPhiUsers()
                      || value.uniqueUsers().size() > 1
                      || (value.uniqueUsers().size() == 1
                          && value.uniqueUsers().iterator().next() != theIf)) {
                    return;
                  }
                }
                if (current != block && !current.exit().isGoto()) {
                  return;
                }
                if (allowedPhis.containsAll(current.getPhis())) {
                  foundPhis.addAll(current.getPhis());
                } else {
                  return;
                }
                workList.addIfNotSeen(current.getPredecessors());
              });
      boolean partial = false;
      for (Phi phi : foundPhis) {
        for (Value value : phi.getOperands()) {
          if (!isConstNumber(value) && !(value.isPhi() && foundPhis.contains(value.asPhi()))) {
            if (!canPartiallyRewrite(block, theIf, initialPhi, foundPhis)) {
              continue candidateLoop;
            }
            partial = true;
            break;
          }
        }
      }
      for (Phi phi : foundPhis) {
        BasicBlock phiBlock = phi.getBlock();
        for (int i = 0; i < phi.getOperands().size(); i++) {
          Value value = phi.getOperand(i);
          if (isConstNumber(value)) {
            BasicBlock predecessor = phiBlock.getPredecessor(i);
            if (!partial || canRetargetPredecessor(block, predecessor, value, theIf)) {
              recordNewTargetForGoto(value, predecessor, theIf, newTargets);
              hasPartialRewrite |= partial;
            }
          }
        }
      }
    }
    return hasPartialRewrite;
  }

  // When only some operands are constant, the predecessors of the constant operands are retargeted
  // and the If block remains reachable from the other predecessors. This is only sound if no value
  // defined in the If block is used outside of it (b/334275655). The If block is processed first
  // when collecting the phis, so a single found phi is the only phi of the If block, used only by
  // the If, and the If block has at most a constant not used outside of it. Named locals and debug
  // values are left untouched.
  private boolean canPartiallyRewrite(
      BasicBlock block, If theIf, Phi initialPhi, Set<Phi> foundPhis) {
    if (foundPhis.size() != 1
        || initialPhi.hasDebugUsers()
        || theIf.hasInValueWithLocalInfo()
        || !theIf.getDebugValues().isEmpty()) {
      return false;
    }
    if (block.getInstructions().size() == 1) {
      return true;
    }
    Instruction constant = block.entry();
    return constant.getDebugValues().isEmpty()
        && !constant.outValue().hasDebugUsers()
        && !constant.outValue().hasLocalInfo();
  }

  @SuppressWarnings("ReferenceEquality")
  private boolean canRetargetPredecessor(
      BasicBlock block, BasicBlock predecessor, Value value, If theIf) {
    if (!predecessor.exit().isGoto()
        || !predecessor.exit().getDebugValues().isEmpty()
        || predecessor.hasCatchSuccessor(block)) {
      return false;
    }
    // The new target must not need a phi operand for the new edge.
    BasicBlock newTarget = targetFromCondition(theIf, value);
    return newTarget != block && !newTarget.hasPhis() && !predecessor.hasCatchSuccessor(newTarget);
  }

  @SuppressWarnings("ReferenceEquality")
  private boolean isNumberAgainstConstNumberIf(If theIf) {
    if (!(theIf.lhs().getType().isInt() || theIf.lhs().getType().isFloat())) {
      return false;
    }
    if (theIf.isZeroTest()) {
      return true;
    }
    assert theIf.lhs().getType() == theIf.rhs().getType();
    return isConstNumber(theIf.lhs()) || isConstNumber(theIf.rhs());
  }

  private Value nonConstNumberOperand(If theIf) {
    return theIf.isZeroTest()
        ? theIf.lhs()
        : (isConstNumber(theIf.lhs()) ? theIf.rhs() : theIf.lhs());
  }

  @SuppressWarnings("ReferenceEquality")
  private List<BasicBlock> computeCandidates(IRCode code) {
    List<BasicBlock> candidates = new ArrayList<>();
    for (BasicBlock block : ListUtils.filter(code.blocks, block -> block.exit().isIf())) {
      If theIf = block.exit().asIf();
      if (!isNumberAgainstConstNumberIf(theIf)) {
        continue;
      }
      Value nonConstNumberOperand = nonConstNumberOperand(theIf);
      if (isNumberAgainstConstNumberIf(theIf)
          && nonConstNumberOperand.isPhi()
          && nonConstNumberOperand.hasSingleUniqueUser()
          && !nonConstNumberOperand.hasPhiUsers()
          && nonConstNumberOperand.getBlock() == theIf.getBlock()) {
        candidates.add(block);
      }
    }
    return candidates;
  }

  private boolean isConstNumber(Value value) {
    return value.isConstNumber() || value.isConstResourceNumber();
  }

  private boolean isConstNumber(Instruction instruction) {
    return instruction.isConstNumber() || instruction.isResourceConstNumber();
  }

  private long getRawValue(Value value) {
    if (value.isConstNumber()) {
      return value.getConstInstruction().asConstNumber().getRawValue();
    }
    assert value.isConstResourceNumber();
    return value.getConstInstruction().asResourceConstNumber().getValue();
  }

  private BasicBlock targetFromCondition(If theIf, Value constForPhi) {
    if (theIf.isZeroTest()) {
      return theIf.targetFromCondition(Long.signum(getRawValue(constForPhi)));
    }
    if (isConstNumber(theIf.lhs())) {
      return theIf.targetFromCondition(getRawValue(theIf.lhs()), getRawValue(constForPhi));
    }
    assert isConstNumber(theIf.rhs());
    return theIf.targetFromCondition(getRawValue(constForPhi), getRawValue(theIf.rhs()));
  }

  private void recordNewTargetForGoto(
      Value value, BasicBlock basicBlock, If theIf, Map<Goto, BasicBlock> newTargets) {
    // The GoTo at the end of basicBlock should target the phiBlock, and should target instead
    // the correct if destination.
    assert basicBlock.exit().isGoto();
    assert value.isConstant();
    BasicBlock newTarget = targetFromCondition(theIf, value);
    Goto aGoto = basicBlock.exit().asGoto();
    newTargets.put(aGoto, newTarget);
  }

  @SuppressWarnings("ReferenceEquality")
  private Set<Phi> getAllowedPhis(Phi initialPhi) {
    WorkList<Phi> workList = WorkList.newIdentityWorkList(initialPhi);
    while (workList.hasNext()) {
      Phi phi = workList.next();
      for (Value operand : phi.getOperands()) {
        if (operand.isPhi()
            && (operand.uniqueUsers().isEmpty() || phi == initialPhi)
            && workList.getSeenSet().containsAll(operand.uniquePhiUsers())) {
          workList.addIfNotSeen(operand.asPhi());
        }
      }
    }
    return workList.getSeenSet();
  }
}
