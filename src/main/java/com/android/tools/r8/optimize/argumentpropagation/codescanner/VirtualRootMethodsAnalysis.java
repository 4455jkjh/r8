// Copyright (c) 2021, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.optimize.argumentpropagation.codescanner;

import com.android.tools.r8.graph.AppInfoWithClassHierarchy;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.ImmediateProgramSubtypingInfo;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.optimize.argumentpropagation.utils.ProgramClassesBidirectedGraph;
import com.android.tools.r8.utils.ThreadUtils;
import com.android.tools.r8.utils.timing.Timing;
import com.google.common.collect.Iterables;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * Computes the set of virtual methods for which we can use a monomorphic method state as well as
 * the mapping from virtual methods to their representative root methods.
 *
 * <p>The analysis can be used to easily mark effectively final classes and methods as final, and
 * therefore does this as a side effect.
 */
public class VirtualRootMethodsAnalysis extends VirtualRootMethodsAnalysisBase {

  public VirtualRootMethodsAnalysis(
      AppView<? extends AppInfoWithClassHierarchy> appView,
      ImmediateProgramSubtypingInfo immediateSubtypingInfo) {
    super(appView, immediateSubtypingInfo);
  }

  public static void promoteClassesAndMethodsToFinal(
      AppView<? extends AppInfoWithClassHierarchy> appView,
      ExecutorService executorService,
      Timing timing)
      throws ExecutionException {
    if (appView.options().isOptimizing() && appView.options().isShrinking()) {
      timing.begin("VirtualRootMethodsAnalysis");
      ImmediateProgramSubtypingInfo immediateSubtypingInfo =
          ImmediateProgramSubtypingInfo.create(appView);
      List<Set<DexProgramClass>> stronglyConnectedComponents =
          new ProgramClassesBidirectedGraph(appView, immediateSubtypingInfo)
              .computeStronglyConnectedComponents();
      ThreadUtils.processItems(
          stronglyConnectedComponents,
          classes -> new VirtualRootMethodsAnalysis(appView, immediateSubtypingInfo).run(classes),
          appView.options().getThreadingModule(),
          executorService);
      timing.end();
    }
  }

  public static class VirtualRootMethodsResult {

    private final List<DexMethod> monomorphicVirtualMethods;
    private final Map<DexMethod, DexMethod> virtualRootMethods;

    private VirtualRootMethodsResult(
        List<DexMethod> monomorphicVirtualMethods, Map<DexMethod, DexMethod> virtualRootMethods) {
      this.monomorphicVirtualMethods = monomorphicVirtualMethods;
      this.virtualRootMethods = virtualRootMethods;
    }

    public List<DexMethod> getMonomorphicVirtualMethods() {
      return monomorphicVirtualMethods;
    }

    public Map<DexMethod, DexMethod> getVirtualRootMethods() {
      return virtualRootMethods;
    }
  }

  public VirtualRootMethodsResult computeVirtualRootMethods(
      Collection<DexProgramClass> stronglyConnectedComponent) {
    // Find all the virtual root methods in the strongly connected component.
    run(stronglyConnectedComponent);

    if (monomorphicVirtualRootMethods.isEmpty()
        && monomorphicVirtualNonRootMethods.isEmpty()
        && virtualRootMethods.isEmpty()) {
      return null;
    }

    List<DexMethod> monomorphicVirtualMethodReferences;
    int monomorphicCount =
        monomorphicVirtualRootMethods.size() + monomorphicVirtualNonRootMethods.size();
    if (monomorphicCount == 0) {
      monomorphicVirtualMethodReferences = Collections.emptyList();
    } else {
      monomorphicVirtualMethodReferences = new ArrayList<>(monomorphicCount);
      for (ProgramMethod method :
          Iterables.concat(monomorphicVirtualRootMethods, monomorphicVirtualNonRootMethods)) {
        monomorphicVirtualMethodReferences.add(method.getReference());
      }
    }
    return new VirtualRootMethodsResult(monomorphicVirtualMethodReferences, virtualRootMethods);
  }

  @Override
  protected void acceptVirtualMethod(ProgramMethod method, VirtualRootMethod virtualRootMethod) {
    promoteToFinalIfPossible(method, virtualRootMethod);
  }

  @Override
  public void forEachSubClass(DexProgramClass clazz, Consumer<DexProgramClass> consumer) {
    Collection<DexProgramClass> subclasses = immediateSubtypingInfo.getSubclasses(clazz);
    if (subclasses.isEmpty()) {
      promoteToFinalIfPossible(clazz);
    } else {
      subclasses.forEach(consumer);
    }
  }

  private void promoteToFinalIfPossible(DexProgramClass clazz) {
    if (!appView.testing().disableMarkingClassesFinal
        && !clazz.isAbstract()
        && !clazz.isInterface()
        && appView.getKeepInfo(clazz).isOptimizationAllowed(appView.options())) {
      clazz.getAccessFlags().promoteToFinal();
    }
  }

  private void promoteToFinalIfPossible(ProgramMethod method, VirtualRootMethod virtualRootMethod) {
    if (!appView.testing().disableMarkingMethodsFinal
        && !method.getHolder().isInterface()
        && !method.getAccessFlags().isAbstract()
        && !virtualRootMethod.hasOverrides()
        && appView.getKeepInfo(method).isOptimizationAllowed(appView.options())) {
      method.getAccessFlags().promoteToFinal();
    }
  }
}
