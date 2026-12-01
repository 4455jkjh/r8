// Copyright (c) 2022, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.utils.positions;

import com.android.tools.r8.debuginfo.DebugRepresentation;
import com.android.tools.r8.dex.code.DexInstruction;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexCode;
import com.android.tools.r8.graph.DexDebugEvent;
import com.android.tools.r8.graph.DexDebugEvent.Default;
import com.android.tools.r8.graph.DexDebugEventVisitor;
import com.android.tools.r8.graph.DexDebugInfo;
import com.android.tools.r8.graph.DexDebugInfo.EventBasedDebugInfo;
import com.android.tools.r8.graph.DexDebugPositionState;
import com.android.tools.r8.graph.DexEncodedMethod;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.ir.code.Position;
import com.android.tools.r8.utils.internal.IntBox;
import com.android.tools.r8.utils.internal.collections.Pair;
import com.android.tools.r8.utils.positions.PositionToMappedRangeMapper.PcBasedDebugInfoRecorder;
import com.android.tools.r8.utils.timing.Timing;
import java.util.ArrayList;
import java.util.List;

public class DexPositionToPcMappedRangeMapper {

  private final AppView<?> appView;
  private final PcBasedDebugInfoRecorder pcBasedDebugInfo;

  public DexPositionToPcMappedRangeMapper(
      AppView<?> appView, PcBasedDebugInfoRecorder pcBasedDebugInfo) {
    this.appView = appView;
    this.pcBasedDebugInfo = pcBasedDebugInfo;
  }

  public List<MappedPosition> optimizeDexCodePositionsForPc(
      ProgramMethod method,
      MethodPositionRemapper positionRemapper,
      int pcEncodingCutoff,
      Timing timing) {
    timing.begin("Pc mapper");
    List<MappedPosition> mappedPositions = new ArrayList<>();
    // Do the actual processing for each method.
    DexCode code = method.getDefinition().getDexCode();
    timing.begin("Convert to event based debug info");
    EventBasedDebugInfo debugInfo = getEventBasedDebugInfo(method.getDefinition(), code, appView);
    timing.end();
    IntBox firstDefaultEventPc = new IntBox(-1);
    IntBox nextInstructionIndex = new IntBox(0);
    Pair<Integer, Position> lastPosition = new Pair<>();
    DexDebugEventVisitor visitor =
        new DexDebugPositionState(
            debugInfo.startLine,
            method.getReference(),
            method.getDefinition().isD8R8Synthesized()) {
          @Override
          public void visit(Default defaultEvent) {
            super.visit(defaultEvent);
            assert getCurrentLine() >= 0;
            if (firstDefaultEventPc.get() < 0) {
              firstDefaultEventPc.set(getCurrentPc());
            }
            Position currentPosition = getPosition();
            if (lastPosition.getSecond() != null) {
              remapAndAddForPc(
                  code,
                  nextInstructionIndex,
                  pcBasedDebugInfo,
                  lastPosition.getFirst(),
                  getCurrentPc(),
                  lastPosition.getSecond(),
                  positionRemapper,
                  mappedPositions,
                  timing);
            }
            lastPosition.setFirst(getCurrentPc());
            lastPosition.setSecond(currentPosition);
          }
        };

    timing.begin("Visit events");
    for (DexDebugEvent event : debugInfo.events) {
      event.accept(visitor);
    }
    timing.end();

    timing.begin("Flush");
    int lastInstructionPc = DebugRepresentation.getLastExecutableInstruction(code).getOffset();
    if (lastPosition.getSecond() != null) {
      remapAndAddForPc(
          code,
          nextInstructionIndex,
          pcBasedDebugInfo,
          lastPosition.getFirst(),
          lastInstructionPc + 1,
          lastPosition.getSecond(),
          positionRemapper,
          mappedPositions,
          timing);
    }
    int nextOptimizedLineNumber = pcBasedDebugInfo.getPcEncoding(lastInstructionPc + 1);
    assert mappedPositions.stream()
        .allMatch(mappedPosition -> mappedPosition.getObfuscatedLine() < nextOptimizedLineNumber);
    positionRemapper.setNextOptimizedLineNumber(nextOptimizedLineNumber);
    timing.end();

    assert !mappedPositions.isEmpty()
        || code.instructions.length == 1
        || !code.hasThrowingInstructions();
    timing.begin("Record pc mapping");
    pcBasedDebugInfo.recordPcMappingFor(method, pcEncodingCutoff);
    timing.end();
    timing.end();
    return mappedPositions;
  }

  private static void remapAndAddForPc(
      DexCode code,
      IntBox nextInstructionIndex,
      PcBasedDebugInfoRecorder debugInfoProvider,
      int startPc,
      int endPc,
      Position position,
      MethodPositionRemapper remapper,
      List<MappedPosition> mappedPositions,
      Timing timing) {
    timing.begin("Remap position");
    Pair<Position, Position> remappedPosition = remapper.createRemappedPosition(position);
    timing.end();
    timing.begin("Update mapped positions");
    Position oldPosition = remappedPosition.getFirst();
    if (startPc < endPc) {
      if (oldPosition.getOutermostCaller().isOutline()) {
        // OutlineFixupBuilder builds each caller's OutlineCallsiteMappingInformation by mapping
        // each individual MappedPosition's obfuscated PC to the caller's placeholder line, and
        // retrace queries that map by exact throwing PC rather than by range. When a method is
        // inlined into an outline, multiple throwing instructions can share the same position
        // interval [startPc, endPc), so emitting only the interval endpoints would miss interior
        // throwing PCs (and endPc - 1 may not even be an instruction offset). Scan
        // code.instructions across [startPc, endPc) (resuming from nextInstructionIndex across
        // intervals) and emit a MappedPosition for every throwing instruction so every throwing PC
        // in the outline is present in the outline callsite map without bloating it with
        // non-throwing or mid-instruction PCs.
        DexInstruction[] instructions = code.instructions;
        int i = nextInstructionIndex.get();
        while (i < instructions.length && instructions[i].getOffset() < startPc) {
          i++;
        }
        int addedCount = 0;
        while (i < instructions.length && instructions[i].getOffset() < endPc) {
          if (instructions[i].canThrow()) {
            mappedPositions.add(
                new MappedPosition(
                    oldPosition, debugInfoProvider.getPcEncoding(instructions[i].getOffset())));
            addedCount++;
          }
          i++;
        }
        nextInstructionIndex.set(i);
        if (addedCount == 0) {
          // Retain at least one MappedPosition (e.g., for an outline left with no throwing
          // instructions whose preamble OutlinePosition was preserved) so its outline method key
          // is still registered in MappedPositionToClassNameMapperBuilder.
          mappedPositions.add(
              new MappedPosition(oldPosition, debugInfoProvider.getPcEncoding(startPc)));
        }
      } else {
        // All PCs in [startPc, endPc) share the same Position and have consecutive PC encodings, so
        // emitting only the first and last PC in the interval produces the exact same coalesced
        // MappedRange in MappedPositionToClassNameMapperBuilder as emitting every PC in the
        // range.
        mappedPositions.add(
            new MappedPosition(oldPosition, debugInfoProvider.getPcEncoding(startPc)));
        if (endPc > startPc + 1) {
          mappedPositions.add(
              new MappedPosition(oldPosition, debugInfoProvider.getPcEncoding(endPc - 1)));
        }
      }
    }
    timing.end();
  }

  // This conversion *always* creates an event based debug info encoding as any non-info will
  // be created as an implicit PC encoding.
  private static EventBasedDebugInfo getEventBasedDebugInfo(
      DexEncodedMethod method, DexCode dexCode, AppView<?> appView) {
    // TODO(b/213411850): Do we need to reconsider conversion here to support pc-based D8 merging?
    if (dexCode.getDebugInfo() == null) {
      return DexDebugInfo.createEventBasedInfoForMethodWithoutDebugInfo(
          method, appView.dexItemFactory());
    }
    assert method.getParameters().size() == dexCode.getDebugInfo().getParameterCount()
        || (dexCode.getDebugInfo().isPcBasedInfo()
            && dexCode.getDebugInfo().getParameterCount() == 0);
    EventBasedDebugInfo debugInfo =
        DexDebugInfo.convertToEventBased(dexCode, appView.dexItemFactory(), method.getReference());
    assert debugInfo != null;
    return debugInfo;
  }
}
