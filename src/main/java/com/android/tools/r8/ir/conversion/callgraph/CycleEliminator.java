// Copyright (c) 2019, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.conversion.callgraph;

import com.android.tools.r8.errors.CompilationError;
import com.android.tools.r8.graph.DexEncodedMethod;
import com.android.tools.r8.utils.collections.ProgramMethodSet;
import com.google.common.collect.Iterators;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

public class CycleEliminator<N extends CycleEliminatorNode<N>> {

  public static final String CYCLIC_FORCE_INLINING_MESSAGE =
      "Unable to satisfy force inlining constraints due to cyclic force inlining";

  private static class CallEdge<N extends CycleEliminatorNode<N>> {

    private final N caller;
    private final N callee;

    CallEdge(N caller, N callee) {
      this.caller = caller;
      this.callee = callee;
    }
  }

  static class StackEntryInfo<N extends CycleEliminatorNode<N>> {

    final int index;
    final N predecessor;

    StackEntryInfo(int index, N predecessor) {
      this.index = index;
      this.predecessor = predecessor;
    }
  }

  private class TargetStack {

    private final List<N> elements = new ArrayList<>();
    private final IntList processedPositions = new IntArrayList();

    void push(N node) {
      elements.add(node);
    }

    N peek() {
      return elements.isEmpty() ? null : elements.get(elements.size() - 1);
    }

    void pop() {
      int lastPosition = elements.size() - 1;
      elements.remove(lastPosition);
      if (!processedPositions.isEmpty()
          && processedPositions.getInt(processedPositions.size() - 1) == lastPosition) {
        processedPositions.removeInt(processedPositions.size() - 1);
      }
    }

    boolean isEmpty() {
      assert !elements.isEmpty() || processedPositions.isEmpty();
      return elements.isEmpty();
    }

    boolean hasProcessedEntryInCycle(StackEntryInfo<N> cycleEntryInfo) {
      if (processedPositions.isEmpty()) {
        return false;
      }
      int lastProcessedPosition = processedPositions.getInt(processedPositions.size() - 1);
      return stackEntryInfo.get(elements.get(lastProcessedPosition)).index > cycleEntryInfo.index;
    }

    N removeFirstUnprocessedEntryInCycle(StackEntryInfo<N> cycleEntryInfo) {
      int low =
          processedPositions.isEmpty()
              ? 0
              : processedPositions.getInt(processedPositions.size() - 1) + 1;
      int high = elements.size() - 1;
      while (low < high) {
        int mid = (low + high) >>> 1;
        if (stackEntryInfo.get(elements.get(mid)).index > cycleEntryInfo.index) {
          high = mid;
        } else {
          low = mid + 1;
        }
      }
      processedPositions.add(low);
      return elements.get(low);
    }
  }

  public static class CycleEliminationResult {

    private Map<DexEncodedMethod, ProgramMethodSet> removedCallEdges;

    CycleEliminationResult(Map<DexEncodedMethod, ProgramMethodSet> removedCallEdges) {
      this.removedCallEdges = removedCallEdges;
    }

    public int numberOfRemovedCallEdges() {
      int numberOfRemovedCallEdges = 0;
      for (ProgramMethodSet nodes : removedCallEdges.values()) {
        numberOfRemovedCallEdges += nodes.size();
      }
      return numberOfRemovedCallEdges;
    }
  }

  // DFS stack.
  private Deque<N> stack = new ArrayDeque<>();

  // Nodes on the DFS stack.
  private Map<N, StackEntryInfo<N>> stackEntryInfo = new IdentityHashMap<>();

  // Subset of the DFS stack, where the nodes on the stack are class initializers.
  //
  // This stack is used to efficiently compute if there is a class initializer on the stack.
  private final TargetStack clinitCallStack = new TargetStack();

  // Subset of the DFS stack, where the nodes on the stack satisfy that the edge from the
  // predecessor to the node itself is a field read edge.
  //
  // This stack is used to efficiently compute if there is a field read edge inside a cycle when
  // a cycle is found.
  private final TargetStack writerStack = new TargetStack();

  // Set of nodes that have been visited entirely in the current traversal and may still reach a
  // cycle.
  private Set<N> marked = new ReferenceOpenHashSet<>();

  // Set of nodes that have been visited entirely from which no cycle can be reached. Kept across
  // traversals so that these nodes are not visited again.
  private final Set<N> acyclic = new ReferenceOpenHashSet<>();

  // The nodes on the DFS stack below this depth may still be able to reach a cycle after they have
  // been visited entirely, and must therefore be added to `marked` rather than `acyclic`. This is
  // set to the size of the stack when a cycle is found and the edge that closes it is kept, and
  // when a node in `marked` is reached.
  private int possiblyCyclicStackDepth = 0;

  // Call edges that should be removed when the caller has been processed. These are not removed
  // directly since that would lead to ConcurrentModificationExceptions.
  private Map<N, Set<N>> calleesToBeRemoved = new IdentityHashMap<>();

  // Field read edges that should be removed when the reader has been processed. These are not
  // removed directly since that would lead to ConcurrentModificationExceptions.
  private Map<N, Set<N>> writersToBeRemoved = new IdentityHashMap<>();

  // Mapping from callee to the set of callers that were removed from the callee.
  private Map<DexEncodedMethod, ProgramMethodSet> removedCallEdges = new IdentityHashMap<>();

  // Set of nodes from which cycle elimination must be rerun to ensure that all cycles will be
  // removed.
  private LinkedHashSet<N> revisit = new LinkedHashSet<>();

  public CycleEliminationResult breakCycles(Collection<N> roots) {
    // Break cycles in this call graph by removing edges causing cycles. We do this in a fixpoint
    // because the algorithm does not guarantee that all cycles will be removed from the graph
    // when we remove an edge in the middle of a cycle that contains another cycle.
    do {
      traverse(roots);
      roots = revisit;
      prepareForNewTraversal();
    } while (!roots.isEmpty());

    CycleEliminationResult result = new CycleEliminationResult(removedCallEdges);
    reset();
    return result;
  }

  private void prepareForNewTraversal() {
    assert calleesToBeRemoved.isEmpty();
    assert clinitCallStack.isEmpty();
    assert possiblyCyclicStackDepth == 0;
    assert stack.isEmpty();
    assert stackEntryInfo.isEmpty();
    assert writersToBeRemoved.isEmpty();
    assert writerStack.isEmpty();
    marked.clear();
    revisit = new LinkedHashSet<>();
  }

  private void reset() {
    assert clinitCallStack.isEmpty();
    assert marked.isEmpty();
    assert revisit.isEmpty();
    assert stack.isEmpty();
    assert stackEntryInfo.isEmpty();
    assert writerStack.isEmpty();
    acyclic.clear();
    removedCallEdges = new IdentityHashMap<>();
  }

  private static class WorkItem<N extends CycleEliminatorNode<N>> {
    boolean isNode() {
      return false;
    }

    NodeWorkItem<N> asNode() {
      return null;
    }

    boolean isIterator() {
      return false;
    }

    IteratorWorkItem<N> asIterator() {
      return null;
    }
  }

  private static class NodeWorkItem<N extends CycleEliminatorNode<N>> extends WorkItem<N> {
    private final N node;

    NodeWorkItem(N node) {
      this.node = node;
    }

    @Override
    boolean isNode() {
      return true;
    }

    @Override
    NodeWorkItem<N> asNode() {
      return this;
    }
  }

  private static class IteratorWorkItem<N extends CycleEliminatorNode<N>> extends WorkItem<N> {
    private final N callerOrReader;
    private final Iterator<N> calleesAndWriters;

    IteratorWorkItem(N callerOrReader, Iterator<N> calleesAndWriters) {
      this.callerOrReader = callerOrReader;
      this.calleesAndWriters = calleesAndWriters;
    }

    @Override
    boolean isIterator() {
      return true;
    }

    @Override
    IteratorWorkItem<N> asIterator() {
      return this;
    }
  }

  private void traverse(Collection<N> roots) {
    Deque<WorkItem<N>> workItems = new ArrayDeque<>(roots.size());
    for (N node : roots) {
      workItems.addLast(new NodeWorkItem<>(node));
    }
    while (!workItems.isEmpty()) {
      WorkItem<N> workItem = workItems.removeFirst();
      if (workItem.isNode()) {
        N node = workItem.asNode().node;
        if (acyclic.contains(node)) {
          continue;
        }
        if (marked.contains(node)) {
          // Already visited all nodes that can be reached from this node.
          possiblyCyclicStackDepth = stack.size();
          continue;
        }

        N predecessor = stack.isEmpty() ? null : stack.peek();
        push(node, predecessor);

        // The callees and writers must be sorted before calling traverse recursively.
        // This ensures that cycles are broken the same way across multiple compilations.
        Iterator<N> calleesAndWriterIterator =
            Iterators.concat(
                node.getCalleesWithDeterministicOrder().iterator(),
                node.getWritersWithDeterministicOrder().iterator());
        workItems.addFirst(new IteratorWorkItem<>(node, calleesAndWriterIterator));
      } else {
        assert workItem.isIterator();
        IteratorWorkItem<N> iteratorWorkItem = workItem.asIterator();
        N newCallerOrReader =
            iterateCalleesAndWriters(
                iteratorWorkItem.calleesAndWriters, iteratorWorkItem.callerOrReader);
        if (newCallerOrReader != null) {
          // We did not finish the work on this iterator, so add it again.
          workItems.addFirst(iteratorWorkItem);
          workItems.addFirst(new NodeWorkItem<>(newCallerOrReader));
        } else {
          assert !iteratorWorkItem.calleesAndWriters.hasNext();
          pop(iteratorWorkItem.callerOrReader);
          // The popped node was at index stack.size() on the stack.
          if (stack.size() < possiblyCyclicStackDepth) {
            possiblyCyclicStackDepth = stack.size();
            marked.add(iteratorWorkItem.callerOrReader);
          } else {
            acyclic.add(iteratorWorkItem.callerOrReader);
          }

          Collection<N> calleesToBeRemovedFromCaller =
              calleesToBeRemoved.remove(iteratorWorkItem.callerOrReader);
          if (calleesToBeRemovedFromCaller != null) {
            calleesToBeRemovedFromCaller.forEach(
                callee -> {
                  callee.removeCaller(iteratorWorkItem.callerOrReader);
                  recordCallEdgeRemoval(iteratorWorkItem.callerOrReader, callee);
                });
          }

          Collection<N> writersToBeRemovedFromReader =
              writersToBeRemoved.remove(iteratorWorkItem.callerOrReader);
          if (writersToBeRemovedFromReader != null) {
            writersToBeRemovedFromReader.forEach(
                writer -> writer.removeReader(iteratorWorkItem.callerOrReader));
          }
        }
      }
    }
  }

  private N iterateCalleesAndWriters(Iterator<N> calleeOrWriterIterator, N callerOrReader) {
    while (calleeOrWriterIterator.hasNext()) {
      N calleeOrWriter = calleeOrWriterIterator.next();
      StackEntryInfo<N> calleeOrWriterStackEntryInfo = stackEntryInfo.get(calleeOrWriter);
      boolean foundCycle = calleeOrWriterStackEntryInfo != null;
      if (!foundCycle) {
        return calleeOrWriter;
      }

      // Found a cycle that needs to be eliminated. If it is a field read edge, then remove it
      // right away.
      boolean isFieldReadEdge = calleeOrWriter.hasReader(callerOrReader);
      if (isFieldReadEdge) {
        removeFieldReadEdge(callerOrReader, calleeOrWriter);
        continue;
      }

      // Otherwise, it is a call edge. Check if there is a field read edge in the cycle, and if
      // so, remove that edge.
      if (removeIncomingEdgeOnStack(
          writerStack, calleeOrWriter, calleeOrWriterStackEntryInfo, this::removeFieldReadEdge)) {
        continue;
      }

      // It is a call edge and the cycle does not contain any field read edges.
      // If it is a call edge to a <clinit>, then remove it.
      if (calleeOrWriter.getMethod().isClassInitializer()) {
        // Calls to class initializers are always safe to remove.
        assert callEdgeRemovalIsSafe(callerOrReader, calleeOrWriter);
        removeCallEdge(callerOrReader, calleeOrWriter);
        continue;
      }

      // Otherwise, check if there is a call edge to a <clinit> method in the cycle, and if so,
      // remove that edge.
      if (removeIncomingEdgeOnStack(
          clinitCallStack, calleeOrWriter, calleeOrWriterStackEntryInfo, this::removeCallEdge)) {
        continue;
      }

      // Otherwise, we remove the call edge if it is safe according to force inlining.
      if (callEdgeRemovalIsSafe(callerOrReader, calleeOrWriter)) {
        // Break the cycle by removing the edge node->calleeOrWriter.
        // Need to remove `calleeOrWriter` from `node.callees` using the iterator to prevent a
        // ConcurrentModificationException.
        removeCallEdge(callerOrReader, calleeOrWriter);
        continue;
      }

      // The call edge cannot be removed due to force inlining. Find another call edge in the
      // cycle that can safely be removed instead.
      possiblyCyclicStackDepth = stack.size();
      LinkedList<N> cycle = extractCycle(calleeOrWriter);

      // Break the cycle by finding an edge that can be removed without breaking force
      // inlining. If that is not possible, this call fails with a compilation error.
      CallEdge<N> edge = findCallEdgeForRemoval(cycle);

      // The edge will be null if this cycle has already been eliminated as a result of
      // another cycle elimination.
      if (edge != null) {
        assert callEdgeRemovalIsSafe(edge.caller, edge.callee);

        // Break the cycle by removing the edge caller->callee.
        removeCallEdge(edge.caller, edge.callee);
        revisit.add(edge.callee);
      }

      // Recover the stack.
      recoverStack(cycle);
    }
    return null;
  }

  private void push(N node, N predecessor) {
    stack.push(node);
    assert !stackEntryInfo.containsKey(node);
    stackEntryInfo.put(node, new StackEntryInfo<>(stack.size() - 1, predecessor));
    if (predecessor != null) {
      if (node.getMethod().isClassInitializer() && node.hasCaller(predecessor)) {
        clinitCallStack.push(node);
      } else if (predecessor.getWritersWithDeterministicOrder().contains(node)) {
        writerStack.push(node);
      }
    }
  }

  @SuppressWarnings("ReferenceEquality")
  private void pop(N node) {
    N popped = stack.pop();
    assert popped == node;
    assert stackEntryInfo.containsKey(node);
    stackEntryInfo.remove(node);
    if (clinitCallStack.peek() == popped) {
      assert writerStack.peek() != popped;
      clinitCallStack.pop();
    } else if (writerStack.peek() == popped) {
      writerStack.pop();
    }
  }

  private void removeCallEdge(N caller, N callee) {
    calleesToBeRemoved.computeIfAbsent(caller, ignore -> new ReferenceOpenHashSet<>()).add(callee);
  }

  private void removeFieldReadEdge(N reader, N writer) {
    writersToBeRemoved.computeIfAbsent(reader, ignore -> new ReferenceOpenHashSet<>()).add(writer);
  }

  private boolean removeIncomingEdgeOnStack(
      TargetStack targetStack,
      N currentCalleeOrWriter,
      StackEntryInfo<N> currentCalleeOrWriterStackEntryInfo,
      BiConsumer<N, N> edgeRemover) {
    if (targetStack.isEmpty()
        || stackEntryInfo.get(targetStack.peek()).index
            <= currentCalleeOrWriterStackEntryInfo.index) {
      return false;
    }
    // The edge that closes the cycle is kept.
    possiblyCyclicStackDepth = stack.size();
    if (targetStack.hasProcessedEntryInCycle(currentCalleeOrWriterStackEntryInfo)) {
      return true;
    }
    N target = targetStack.removeFirstUnprocessedEntryInCycle(currentCalleeOrWriterStackEntryInfo);
    StackEntryInfo<N> targetStackEntryInfo = stackEntryInfo.get(target);
    assert verifyCycleSatisfies(
        currentCalleeOrWriter,
        cycle -> cycle.contains(target) && cycle.contains(targetStackEntryInfo.predecessor));
    edgeRemover.accept(targetStackEntryInfo.predecessor, target);
    revisit.add(target);
    return true;
  }

  // TODO(b/270398965): Replace LinkedList.
  @SuppressWarnings({"JdkObsolete", "NonApiType", "ReferenceEquality"})
  private LinkedList<N> extractCycle(N entry) {
    LinkedList<N> cycle = new LinkedList<>();
    do {
      assert !stack.isEmpty();
      cycle.add(stack.pop());
    } while (cycle.getLast() != entry);
    return cycle;
  }

  @SuppressWarnings("NonApiType")
  private boolean verifyCycleSatisfies(N entry, Predicate<LinkedList<N>> predicate) {
    LinkedList<N> cycle = extractCycle(entry);
    assert predicate.test(cycle);
    recoverStack(cycle);
    return true;
  }

  @SuppressWarnings("NonApiType")
  private CallEdge<N> findCallEdgeForRemoval(LinkedList<N> extractedCycle) {
    N callee = extractedCycle.getLast();
    for (N caller : extractedCycle) {
      if (caller.hasWriter(callee)) {
        // Not a call edge.
        assert !caller.hasCallee(callee);
        assert !callee.hasCaller(caller);
        callee = caller;
        continue;
      }
      if (!caller.hasCallee(callee)) {
        // No need to break any edges since this cycle has already been broken previously.
        assert !callee.hasCaller(caller);
        return null;
      }
      if (callEdgeRemovalIsSafe(caller, callee)) {
        return new CallEdge<N>(caller, callee);
      }
      callee = caller;
    }
    throw new CompilationError(CYCLIC_FORCE_INLINING_MESSAGE);
  }

  private static <N extends CycleEliminatorNode<N>> boolean callEdgeRemovalIsSafe(
      N callerOrReader, N calleeOrWriter) {
    // All call edges where the callee is a method that should be force inlined must be kept,
    // to guarantee that the IR converter will process the callee before the caller.
    assert calleeOrWriter.hasCaller(callerOrReader);
    return !calleeOrWriter.getMethod().getOptimizationInfo().forceInline();
  }

  private void recordCallEdgeRemoval(N caller, N callee) {
    removedCallEdges
        .computeIfAbsent(callee.getMethod(), ignore -> ProgramMethodSet.create(2))
        .add(caller.getProgramMethod());
  }

  @SuppressWarnings("NonApiType")
  private void recoverStack(LinkedList<N> extractedCycle) {
    Iterator<N> descendingIt = extractedCycle.descendingIterator();
    while (descendingIt.hasNext()) {
      stack.push(descendingIt.next());
    }
  }
}
