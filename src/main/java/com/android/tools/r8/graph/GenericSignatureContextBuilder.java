// Copyright (c) 2021, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.graph;

import static com.android.tools.r8.graph.GenericSignatureContextBuilder.TypeParameterContext.empty;

import com.android.tools.r8.graph.GenericSignature.ClassSignature;
import com.android.tools.r8.graph.GenericSignature.FieldTypeSignature;
import com.android.tools.r8.graph.GenericSignature.FormalTypeParameter;
import com.android.tools.r8.graph.GenericSignature.MethodTypeSignature;
import com.android.tools.r8.utils.ThreadUtils;
import com.android.tools.r8.utils.internal.collections.WorkList;
import com.google.common.collect.Iterables;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;
import java.util.function.Predicate;

public class GenericSignatureContextBuilder {

  private final Map<DexReference, TypeParameterSubstitutions> formalsInfo;
  private final Map<DexReference, DexReference> enclosingInfo;

  private static class TypeParameterSubstitutions {

    private final Map<String, FieldTypeSignature> parametersWithBounds;

    private TypeParameterSubstitutions(Map<String, FieldTypeSignature> parametersWithBounds) {
      this.parametersWithBounds = parametersWithBounds;
    }

    private static TypeParameterSubstitutions create(List<FormalTypeParameter> formals) {
      Map<String, FieldTypeSignature> map = new HashMap<>();
      formals.forEach(
          formal -> {
            if (formal.getClassBound() != null
                && formal.getClassBound().hasSignature()
                && formal.getClassBound().isClassTypeSignature()) {
              map.put(formal.getName(), formal.getClassBound());
            } else if (!formal.getInterfaceBounds().isEmpty()
                && formal.getInterfaceBounds().get(0).isClassTypeSignature()) {
              map.put(formal.getName(), formal.getInterfaceBounds().get(0));
            } else {
              map.put(formal.getName(), null);
            }
          });
      return new TypeParameterSubstitutions(map);
    }
  }

  public static class TypeParameterContext {
    private static final TypeParameterContext EMPTY =
        new TypeParameterContext(Collections.emptyMap(), Collections.emptySet());

    private final Map<String, FieldTypeSignature> prunedParametersWithBounds;
    private final Set<String> liveParameters;

    private TypeParameterContext(
        Map<String, FieldTypeSignature> prunedParametersWithBounds, Set<String> liveParameters) {
      this.prunedParametersWithBounds = prunedParametersWithBounds;
      this.liveParameters = liveParameters;
    }

    private TypeParameterContext combine(TypeParameterSubstitutions information, boolean dead) {
      if (information == null) {
        return this;
      }
      return dead
          ? addPrunedSubstitutions(information.parametersWithBounds)
          : addLiveParameters(information.parametersWithBounds.keySet());
    }

    public static TypeParameterContext empty() {
      return EMPTY;
    }

    public boolean isLiveParameter(String parameterName) {
      return liveParameters.contains(parameterName);
    }

    public FieldTypeSignature getPrunedSubstitution(String parameterName) {
      assert !isLiveParameter(parameterName);
      return prunedParametersWithBounds.get(parameterName);
    }

    public TypeParameterContext addLiveParameters(Collection<String> typeParameters) {
      if (typeParameters.isEmpty()) {
        return this;
      }
      HashSet<String> newLiveParameters = new HashSet<>();
      newLiveParameters.addAll(liveParameters);
      newLiveParameters.addAll(typeParameters);
      HashMap<String, FieldTypeSignature> newPruned = new HashMap<>();
      prunedParametersWithBounds.forEach(
          (name, type) -> {
            if (!typeParameters.contains(name)) {
              newPruned.put(name, type);
            }
          });
      return new TypeParameterContext(newPruned, newLiveParameters);
    }

    public TypeParameterContext addPrunedSubstitutions(
        Map<String, FieldTypeSignature> substitutions) {
      if (substitutions.isEmpty()) {
        return this;
      }
      HashMap<String, FieldTypeSignature> newPruned = new HashMap<>();
      newPruned.putAll(prunedParametersWithBounds);
      newPruned.putAll(substitutions);
      HashSet<String> newLiveParameters = new HashSet<>();
      liveParameters.forEach(
          name -> {
            if (!substitutions.containsKey(name)) {
              newLiveParameters.add(name);
            }
          });
      return new TypeParameterContext(newPruned, newLiveParameters);
    }
  }

  private GenericSignatureContextBuilder(
      Map<DexReference, TypeParameterSubstitutions> formalsInfo,
      Map<DexReference, DexReference> enclosingInfo) {
    this.formalsInfo = formalsInfo;
    this.enclosingInfo = enclosingInfo;
  }

  public static GenericSignatureContextBuilder create(AppView<?> appView) {
    DirectMappedDexApplication app = appView.app().asDirect();
    Iterable<DexClass> classes =
        Iterables.concat(appView.appInfo().classes(), app.classpathClasses());
    return create(appView, classes, programOrClasspathDefinitionFor(app));
  }

  private static Function<DexType, DexClass> programOrClasspathDefinitionFor(
      DirectMappedDexApplication app) {
    return type -> {
      ProgramOrClasspathClass clazz = app.programOrClasspathDefinitionFor(type);
      return clazz != null ? clazz.asDexClass() : null;
    };
  }

  public static GenericSignatureContextBuilder create(
      AppView<?> appView, ExecutorService executorService) throws ExecutionException {
    if (!appView.options().parseSignatureAttribute()) {
      return null;
    }
    DirectMappedDexApplication app = appView.app().asDirect();
    Map<DexReference, TypeParameterSubstitutions> formalsInfo = new ConcurrentHashMap<>();
    Map<DexReference, DexReference> enclosingInfo = new ConcurrentHashMap<>();
    Set<DexMethod> seenEnclosingMethods = ConcurrentHashMap.newKeySet();
    Function<DexType, DexClass> includedDefinitionFor = programOrClasspathDefinitionFor(app);
    // Each class in programClasses and classpathClasses has a distinct DexType, so per-class puts
    // into formalsInfo and enclosingInfo target disjoint keys; seenEnclosingMethods deduplicates
    // concurrent writes for shared enclosing methods.
    Iterable<DexClass> classes =
        Iterables.concat(appView.appInfo().classes(), app.classpathClasses());
    ThreadUtils.processItems(
        classes::forEach,
        clazz ->
            processClass(
                clazz, includedDefinitionFor, formalsInfo, enclosingInfo, seenEnclosingMethods),
        appView.options().getThreadingModule(),
        executorService);
    return new GenericSignatureContextBuilder(formalsInfo, enclosingInfo);
  }

  private static GenericSignatureContextBuilder create(
      AppView<?> appView,
      Iterable<? extends DexClass> classes,
      Function<DexType, DexClass> includedDefinitionFor) {
    if (!appView.options().parseSignatureAttribute()) {
      return null;
    }
    Map<DexReference, TypeParameterSubstitutions> formalsInfo = new IdentityHashMap<>();
    Map<DexReference, DexReference> enclosingInfo = new IdentityHashMap<>();
    Set<DexMethod> seenEnclosingMethods = new ReferenceOpenHashSet<>();
    for (DexClass clazz : classes) {
      processClass(clazz, includedDefinitionFor, formalsInfo, enclosingInfo, seenEnclosingMethods);
    }
    return new GenericSignatureContextBuilder(formalsInfo, enclosingInfo);
  }

  private static void processClass(
      DexClass clazz,
      Function<DexType, DexClass> includedDefinitionFor,
      Map<DexReference, TypeParameterSubstitutions> formalsInfo,
      Map<DexReference, DexReference> enclosingInfo,
      Set<DexMethod> seenEnclosingMethods) {
    // Build up a map of type variables to bounds for every reference such that we can
    // lookup the information even after we prune the generic signatures.
    ClassSignature classSignature = clazz.getClassSignature();
    if (classSignature.isValid() && !classSignature.getFormalTypeParameters().isEmpty()) {
      formalsInfo.put(
          clazz.getReference(),
          TypeParameterSubstitutions.create(classSignature.getFormalTypeParameters()));
    }
    // Build up an enclosing class context such that the enclosing class can be looked up
    // even after inner class and enclosing method attribute attributes are removed.
    InnerClassAttribute innerClassAttribute = clazz.getInnerClassAttributeForThisClass();
    if (innerClassAttribute != null && innerClassAttribute.getOuter() != null) {
      enclosingInfo.put(clazz.getType(), innerClassAttribute.getOuter());
    }
    EnclosingMethodAttribute enclosingMethodAttribute = clazz.getEnclosingMethodAttribute();
    if (enclosingMethodAttribute != null) {
      DexMethod enclosingMethod = enclosingMethodAttribute.getEnclosingMethod();
      if (enclosingMethod != null) {
        enclosingInfo.put(clazz.getType(), enclosingMethod);
        // computeTypeParameterContext() always starts from a DexType, so method formals are only
        // ever queried for methods reached via enclosingInfo. Looking up enclosing methods on
        // their holders directly avoids scanning every method of every class.
        if (seenEnclosingMethods.add(enclosingMethod)) {
          DexClass enclosingHolder = includedDefinitionFor.apply(enclosingMethod.getHolderType());
          if (enclosingHolder != null && enclosingHolder.getClassSignature().isValid()) {
            DexEncodedMethod method = enclosingHolder.lookupMethod(enclosingMethod);
            if (method != null) {
              MethodTypeSignature methodSignature = method.getGenericSignature();
              if (methodSignature.isValid()
                  && !methodSignature.getFormalTypeParameters().isEmpty()) {
                formalsInfo.put(
                    enclosingMethod,
                    TypeParameterSubstitutions.create(methodSignature.getFormalTypeParameters()));
              }
            }
          }
        }
      } else {
        assert enclosingMethodAttribute.hasEnclosingClass();
        enclosingInfo.put(clazz.getType(), enclosingMethodAttribute.getEnclosingClass());
      }
    }
  }

  public static GenericSignatureContextBuilder createForSingleClass(
      AppView<?> appView, DexProgramClass clazz) {
    Set<DexProgramClass> seenSet =
        WorkList.newIdentityWorkList(clazz)
            .process(
                (current, workList) -> {
                  DexClass outer = null;
                  if (current.getEnclosingMethodAttribute() != null) {
                    outer =
                        appView.definitionFor(
                            current.getEnclosingMethodAttribute().getEnclosingType());
                  } else if (current.getInnerClassAttributeForThisClass() != null) {
                    outer =
                        appView.definitionFor(
                            current.getInnerClassAttributeForThisClass().getOuter());
                  }
                  if (outer != null && outer.isProgramClass()) {
                    workList.addIfNotSeen(outer.asProgramClass());
                  }
                })
            .getSeenSet();
    return create(
        appView,
        seenSet,
        type -> {
          // Only include holders in seenSet, matching the input class set.
          DexClass definition = appView.appInfo().definitionForWithoutExistenceAssert(type);
          return definition != null && seenSet.contains(definition) ? definition : null;
        });
  }

  public TypeParameterContext computeTypeParameterContext(
      AppView<?> appView, DexType type, Predicate<DexType> wasPruned) {
    assert !wasPruned.test(type) : "Building context for pruned type";
    return computeTypeParameterContext(appView, type, wasPruned, false, null);
  }

  @SuppressWarnings("ReferenceEquality")
  private TypeParameterContext computeTypeParameterContext(
      AppView<?> appView,
      DexReference reference,
      Predicate<DexType> wasPruned,
      boolean seenPruned,
      Object seen) {
    if (reference == null) {
      return empty();
    }

    // Optimize seen set to be null when empty and a DexReference when it only has one element.
    if (seen == null) {
      seen = reference;
    } else if (seen instanceof DexReference) {
      if (seen == reference) {
        return empty();
      }
      DexReference tmp = (DexReference) seen;
      seen = new ReferenceOpenHashSet<>();
      ((Set<DexReference>) seen).add(tmp);
    }
    assert seen != null;
    assert seen instanceof DexReference || seen instanceof Set;
    if (seen instanceof Set) {
      if (!((Set<DexReference>) seen).add(reference)) {
        return empty();
      }
    }

    DexType contextType = reference.getContextType();
    // TODO(b/187035453): We should visit generic signatures in the enqueuer.
    DexClass clazz = appView.appInfo().definitionForWithoutExistenceAssert(contextType);
    boolean prunedHere = seenPruned;
    // If the class cannot be looked up and it is not missing it was pruned here.
    prunedHere |=
        clazz == null
            && appView.hasLiveness()
            && !appView.withLiveness().appInfo().getMissingClasses().contains(contextType);
    // Lookup the formals in the enclosing context.
    TypeParameterSubstitutions formalsInfo = this.formalsInfo.get(contextType);
    // If formals has been pruned then the context is also pruned here.
    prunedHere |=
        clazz != null
            && formalsInfo != null
            && !formalsInfo.parametersWithBounds.isEmpty()
            && clazz.getClassSignature().getFormalTypeParameters().isEmpty();
    DexReference enclosingReference = enclosingInfo.get(contextType);
    TypeParameterContext typeParameterContext =
        computeTypeParameterContext(
                appView,
                enclosingReference,
                wasPruned,
                prunedHere
                    || hasPrunedRelationship(appView, enclosingReference, contextType, wasPruned),
                seen)
            // Add formals for the context
            .combine(formalsInfo, prunedHere);
    if (!reference.isDexMethod()) {
      return typeParameterContext;
    }
    TypeParameterSubstitutions methodFormals = this.formalsInfo.get(reference);
    if (methodFormals == null) {
      return typeParameterContext;
    }
    if (clazz != null && !prunedHere) {
      DexEncodedMethod method = clazz.lookupMethod(reference.asDexMethod());
      prunedHere =
          method == null
              || (!methodFormals.parametersWithBounds.isEmpty()
                  && method.getGenericSignature().getFormalTypeParameters().isEmpty());
    }
    return typeParameterContext.combine(methodFormals, prunedHere);
  }

  @SuppressWarnings("ReferenceEquality")
  public boolean hasPrunedRelationship(
      AppView<?> appView,
      DexReference enclosingReference,
      DexType enclosedClassType,
      Predicate<DexType> wasPruned) {
    assert enclosedClassType != null;
    if (enclosingReference == null) {
      // There is no relationship, so it does not really matter what we return since the
      // algorithm will return the base case.
      return true;
    }
    if (wasPruned.test(enclosingReference.getContextType()) || wasPruned.test(enclosedClassType)) {
      return true;
    }
    // TODO(b/187035453): We should visit generic signatures in the enqueuer.
    DexClass enclosingClass =
        appView.appInfo().definitionForWithoutExistenceAssert(enclosingReference.getContextType());
    DexClass enclosedClass =
        appView.appInfo().definitionForWithoutExistenceAssert(enclosedClassType);
    if (enclosingClass == null || enclosedClass == null) {
      return true;
    }
    if (enclosedClass.getEnclosingMethodAttribute() != null) {
      return enclosingReference.isDexMethod()
          ? enclosedClass.getEnclosingMethodAttribute().getEnclosingMethod() != enclosingReference
          : enclosedClass.getEnclosingMethodAttribute().getEnclosingClass() != enclosingReference;
    } else {
      InnerClassAttribute innerClassAttribute = enclosedClass.getInnerClassAttributeForThisClass();
      return innerClassAttribute == null || innerClassAttribute.getOuter() != enclosingReference;
    }
  }

  public static boolean hasGenericTypeVariables(
      AppView<?> appView, DexType type, Predicate<DexType> wasPruned) {
    if (wasPruned.test(type)) {
      return false;
    }
    DexClass clazz = appView.definitionFor(type);
    if (clazz == null || clazz.isNotProgramClass() || clazz.getClassSignature().isInvalid()) {
      return true;
    }
    return !clazz.getClassSignature().getFormalTypeParameters().isEmpty();
  }
}
