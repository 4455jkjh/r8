// Copyright (c) 2022, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.asm;

import static com.android.tools.r8.keepanno.utils.DescriptorUtils.getDescriptorFromClassInternalName;

import com.android.tools.r8.keepanno.asm.ClassNameParser.ClassNameProperty;
import com.android.tools.r8.keepanno.asm.ConstraintPropertiesParser.ConstraintsProperty;
import com.android.tools.r8.keepanno.asm.InstanceOfParser.InstanceOfProperties;
import com.android.tools.r8.keepanno.asm.StringPatternParser.StringProperty;
import com.android.tools.r8.keepanno.asm.TypeParser.TypeProperty;
import com.android.tools.r8.keepanno.ast.AccessVisibility;
import com.android.tools.r8.keepanno.ast.AnnotationConstants;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.Binding;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.Condition;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.Edge;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.FieldAccess;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.ForApi;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.Item;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.Kind;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.MemberAccess;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.MethodAccess;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.Target;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsedByReflection;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToAccessAnnotatedField;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToAccessAnnotatedMethod;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToAccessField;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToAccessMethod;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToConstruct;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToConstructAnnotated;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToReadAnnotation;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToReadClassAnnotation;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToReadClassName;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToReadConstructorAnnotation;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToReadFieldAnnotation;
import com.android.tools.r8.keepanno.ast.AnnotationConstants.UsesReflectionToReadMethodAnnotation;
import com.android.tools.r8.keepanno.ast.KeepAnnotationPattern;
import com.android.tools.r8.keepanno.ast.KeepBindingReference;
import com.android.tools.r8.keepanno.ast.KeepBindings;
import com.android.tools.r8.keepanno.ast.KeepBindings.KeepBindingSymbol;
import com.android.tools.r8.keepanno.ast.KeepCheck;
import com.android.tools.r8.keepanno.ast.KeepCheck.KeepCheckKind;
import com.android.tools.r8.keepanno.ast.KeepClassBindingReference;
import com.android.tools.r8.keepanno.ast.KeepClassItemPattern;
import com.android.tools.r8.keepanno.ast.KeepClassPattern;
import com.android.tools.r8.keepanno.ast.KeepCondition;
import com.android.tools.r8.keepanno.ast.KeepConsequences;
import com.android.tools.r8.keepanno.ast.KeepConstraint;
import com.android.tools.r8.keepanno.ast.KeepConstraints;
import com.android.tools.r8.keepanno.ast.KeepDeclaration;
import com.android.tools.r8.keepanno.ast.KeepEdge;
import com.android.tools.r8.keepanno.ast.KeepEdgeMetaInfo;
import com.android.tools.r8.keepanno.ast.KeepFieldAccessPattern;
import com.android.tools.r8.keepanno.ast.KeepFieldNamePattern;
import com.android.tools.r8.keepanno.ast.KeepFieldPattern;
import com.android.tools.r8.keepanno.ast.KeepFieldTypePattern;
import com.android.tools.r8.keepanno.ast.KeepInstanceOfPattern;
import com.android.tools.r8.keepanno.ast.KeepItemPattern;
import com.android.tools.r8.keepanno.ast.KeepMemberAccessPattern;
import com.android.tools.r8.keepanno.ast.KeepMemberAccessPattern.BuilderBase;
import com.android.tools.r8.keepanno.ast.KeepMemberBindingReference;
import com.android.tools.r8.keepanno.ast.KeepMemberItemPattern;
import com.android.tools.r8.keepanno.ast.KeepMemberPattern;
import com.android.tools.r8.keepanno.ast.KeepMethodAccessPattern;
import com.android.tools.r8.keepanno.ast.KeepMethodNamePattern;
import com.android.tools.r8.keepanno.ast.KeepMethodParametersPattern;
import com.android.tools.r8.keepanno.ast.KeepMethodPattern;
import com.android.tools.r8.keepanno.ast.KeepMethodReturnTypePattern;
import com.android.tools.r8.keepanno.ast.KeepPreconditions;
import com.android.tools.r8.keepanno.ast.KeepQualifiedClassNamePattern;
import com.android.tools.r8.keepanno.ast.KeepStringPattern;
import com.android.tools.r8.keepanno.ast.KeepTarget;
import com.android.tools.r8.keepanno.ast.KeepTypePattern;
import com.android.tools.r8.keepanno.ast.OptionalPattern;
import com.android.tools.r8.keepanno.ast.ParsingContext;
import com.android.tools.r8.keepanno.ast.ParsingContext.AnnotationParsingContext;
import com.android.tools.r8.keepanno.ast.ParsingContext.ClassParsingContext;
import com.android.tools.r8.keepanno.ast.ParsingContext.FieldParsingContext;
import com.android.tools.r8.keepanno.ast.ParsingContext.MethodParsingContext;
import com.android.tools.r8.keepanno.ast.ParsingContext.PropertyParsingContext;
import com.google.common.collect.ImmutableList;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

public class KeepEdgeReader implements Opcodes {

  public static int ASM_VERSION = ASM9;

  public static boolean isClassKeepAnnotation(String descriptor, boolean visible) {
    return !visible && isEmbeddedAnnotation(descriptor);
  }

  public static boolean isFieldKeepAnnotation(String descriptor, boolean visible) {
    return !visible && isEmbeddedAnnotation(descriptor);
  }

  public static boolean isMethodKeepAnnotation(String descriptor, boolean visible) {
    return !visible && isEmbeddedAnnotation(descriptor);
  }

  private static boolean isEmbeddedAnnotation(String descriptor) {
    if (AnnotationConstants.Edge.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflection.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToConstruct.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToConstructAnnotated.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToAccessMethod.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToAccessAnnotatedMethod.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToAccessField.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToAccessAnnotatedField.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadAnnotation.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadClassAnnotation.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadMethodAnnotation.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadConstructorAnnotation.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadFieldAnnotation.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadClassName.isDescriptor(descriptor)
        || AnnotationConstants.UnconditionallyKeep.isDescriptor(descriptor)
        || AnnotationConstants.ForApi.isDescriptor(descriptor)
        || AnnotationConstants.UsedByReflection.isDescriptor(descriptor)
        || AnnotationConstants.UsedByNative.isDescriptor(descriptor)
        || AnnotationConstants.CheckRemoved.isDescriptor(descriptor)
        || AnnotationConstants.CheckOptimizedOut.isDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToConstruct.isKotlinRepeatableContainerDescriptor(
            descriptor)
        || AnnotationConstants.UsesReflectionToConstructAnnotated
            .isKotlinRepeatableContainerDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToAccessMethod.isKotlinRepeatableContainerDescriptor(
            descriptor)
        || AnnotationConstants.UsesReflectionToAccessAnnotatedMethod
            .isKotlinRepeatableContainerDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToAccessField.isKotlinRepeatableContainerDescriptor(
            descriptor)
        || AnnotationConstants.UsesReflectionToAccessAnnotatedField
            .isKotlinRepeatableContainerDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadAnnotation.isKotlinRepeatableContainerDescriptor(
            descriptor)
        || AnnotationConstants.UsesReflectionToReadClassAnnotation
            .isKotlinRepeatableContainerDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadMethodAnnotation
            .isKotlinRepeatableContainerDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadConstructorAnnotation
            .isKotlinRepeatableContainerDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadFieldAnnotation
            .isKotlinRepeatableContainerDescriptor(descriptor)
        || AnnotationConstants.UsesReflectionToReadClassName.isKotlinRepeatableContainerDescriptor(
            descriptor)) {
      return true;
    }
    return false;
  }

  private static String kotlinTypeToJavaType(String kotlinType) {
    switch (kotlinType) {
      case "Boolean":
        return "boolean";
      case "Byte":
        return "byte";
      case "Short":
        return "short";
      case "Char":
        return "char";
      case "Int":
        return "int";
      case "Long":
        return "long";
      case "Float":
        return "float";
      case "Double":
        return "double";
      default:
        return kotlinType;
    }
  }

  public static List<KeepDeclaration> readKeepEdges(byte[] classFileBytes) {
    return internalReadKeepEdges(classFileBytes, true);
  }

  public static ClassVisitor getClassVisitor(
      Parent<KeepDeclaration> consumer, ClassVisitor classVisitor) {
    return new KeepEdgeClassVisitor(true, consumer, classVisitor);
  }

  private static List<KeepDeclaration> internalReadKeepEdges(
      byte[] classFileBytes, boolean readEmbedded) {
    ClassReader reader = new ClassReader(classFileBytes);
    List<KeepDeclaration> declarations = new ArrayList<>();
    reader.accept(new KeepEdgeClassVisitor(readEmbedded, declarations::add), ClassReader.SKIP_CODE);
    return declarations;
  }

  public static AnnotationVisitor createClassKeepAnnotationVisitor(
      String descriptor,
      boolean visible,
      boolean readEmbedded,
      String className,
      AnnotationParsingContext parsingContext,
      Consumer<KeepDeclaration> callback) {
    return KeepEdgeClassVisitor.createAnnotationVisitor(
        descriptor,
        visible,
        readEmbedded,
        callback,
        parsingContext,
        className,
        builder -> {
          builder.setContextFromClassDescriptor(
              KeepEdgeReaderUtils.getDescriptorFromClassTypeName(className));
        },
        null);
  }

  public static AnnotationVisitor createFieldKeepAnnotationVisitor(
      String descriptor,
      boolean visible,
      boolean readEmbedded,
      String className,
      String fieldName,
      String fieldTypeDescriptor,
      AnnotationParsingContext parsingContext,
      Consumer<KeepDeclaration> callback) {
    return KeepEdgeFieldVisitor.createAnnotationVisitor(
        descriptor,
        visible,
        readEmbedded,
        callback::accept,
        parsingContext,
        className,
        fieldName,
        fieldTypeDescriptor,
        builder -> {
          builder.setContextFromFieldDescriptor(
              KeepEdgeReaderUtils.getDescriptorFromClassTypeName(className),
              fieldName,
              fieldTypeDescriptor);
        },
        null);
  }

  public static AnnotationVisitor createMethodKeepAnnotationVisitor(
      String descriptor,
      boolean visible,
      boolean readEmbedded,
      String className,
      String methodName,
      String methodDescriptor,
      AnnotationParsingContext parsingContext,
      Consumer<KeepDeclaration> callback) {
    return KeepEdgeMethodVisitor.createAnnotationVisitor(
        descriptor,
        visible,
        readEmbedded,
        callback::accept,
        parsingContext,
        className,
        methodName,
        methodDescriptor,
        (KeepEdgeMetaInfo.Builder builder) -> {
          builder.setContextFromMethodDescriptor(
              KeepEdgeReaderUtils.getDescriptorFromClassTypeName(className),
              methodName,
              methodDescriptor);
        },
        null);
  }

  private static KeepClassBindingReference classReferenceFromName(
      String className, UserBindingsHelper bindingsHelper) {
    return bindingsHelper.defineFreshClassBinding(
        KeepClassItemPattern.builder()
            .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
            .build());
  }

  /** Internal copy of the user-facing KeepItemKind */
  public enum ItemKind {
    ONLY_CLASS,
    ONLY_MEMBERS,
    ONLY_METHODS,
    ONLY_FIELDS,
    CLASS_AND_MEMBERS,
    CLASS_AND_METHODS,
    CLASS_AND_FIELDS;

    private static ItemKind fromString(String name) {
      switch (name) {
        case Kind.ONLY_CLASS:
          return ONLY_CLASS;
        case Kind.ONLY_MEMBERS:
          return ONLY_MEMBERS;
        case Kind.ONLY_METHODS:
          return ONLY_METHODS;
        case Kind.ONLY_FIELDS:
          return ONLY_FIELDS;
        case Kind.CLASS_AND_MEMBERS:
          return CLASS_AND_MEMBERS;
        case Kind.CLASS_AND_METHODS:
          return CLASS_AND_METHODS;
        case Kind.CLASS_AND_FIELDS:
          return CLASS_AND_FIELDS;
        default:
          return null;
      }
    }

    private boolean isOnlyClass() {
      return equals(ONLY_CLASS);
    }

    private boolean requiresMembers() {
      // If requiring members it is fine to have the more specific methods or fields.
      return includesMembers();
    }

    private boolean requiresMethods() {
      return equals(ONLY_METHODS) || equals(CLASS_AND_METHODS);
    }

    private boolean requiresFields() {
      return equals(ONLY_FIELDS) || equals(CLASS_AND_FIELDS);
    }

    private boolean includesClassAndMembers() {
      return includesClass() && includesMembers();
    }

    private boolean includesClass() {
      return equals(ONLY_CLASS)
          || equals(CLASS_AND_MEMBERS)
          || equals(CLASS_AND_METHODS)
          || equals(CLASS_AND_FIELDS);
    }

    private boolean includesMembers() {
      return !equals(ONLY_CLASS);
    }

    private boolean includesMethod() {
      return equals(ONLY_MEMBERS)
          || equals(ONLY_METHODS)
          || equals(CLASS_AND_MEMBERS)
          || equals(CLASS_AND_METHODS);
    }

    private boolean includesField() {
      return equals(ONLY_MEMBERS)
          || equals(ONLY_FIELDS)
          || equals(CLASS_AND_MEMBERS)
          || equals(CLASS_AND_FIELDS);
    }
  }

  private static class KeepEdgeClassVisitor extends ClassVisitor {
    private final boolean readEmbedded;
    private final Parent<KeepDeclaration> parent;
    private String className;
    private ClassParsingContext parsingContext;

    public KeepEdgeClassVisitor(boolean readEmbedded, Parent<KeepDeclaration> parent) {
      this(readEmbedded, parent, null);
    }

    public KeepEdgeClassVisitor(
        boolean readEmbedded, Parent<KeepDeclaration> parent, ClassVisitor classVisitor) {
      super(ASM_VERSION, classVisitor);
      this.readEmbedded = readEmbedded;
      this.parent = parent;
    }

    private static String binaryNameToTypeName(String binaryName) {
      return binaryName.replace('/', '.');
    }

    @Override
    public void visit(
        int version,
        int access,
        String name,
        String signature,
        String superName,
        String[] interfaces) {
      super.visit(version, access, name, signature, superName, interfaces);
      className = binaryNameToTypeName(name);
      parsingContext = ClassParsingContext.fromName(className);
    }

    private AnnotationParsingContext annotationParsingContext(String descriptor) {
      return parsingContext.annotation(descriptor);
    }

    @Override
    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(descriptor, visible);
      return createAnnotationVisitor(
          descriptor,
          visible,
          readEmbedded,
          parent::accept,
          annotationParsingContext(descriptor),
          className,
          this::setContext,
          annotationVisitor);
    }

    private static AnnotationVisitor createAnnotationVisitor(
        String descriptor,
        boolean visible,
        boolean readEmbedded,
        Consumer<KeepDeclaration> parent,
        AnnotationParsingContext parsingContext,
        String className,
        Consumer<KeepEdgeMetaInfo.Builder> baseSetContext,
        AnnotationVisitor annotationVisitor) {
      // Skip any visible annotations as keep annotations are not runtime visible.
      if (visible) {
        return annotationVisitor;
      }

      if (!readEmbedded || !isEmbeddedAnnotation(descriptor)) {
        return annotationVisitor;
      }
      // Record the annotation package so KeepRuleExtractor can emit a matching -dontwarn rule.
      Consumer<KeepEdgeMetaInfo.Builder> setContext =
          baseSetContext.andThen(builder -> builder.setAnnotationPackageFromDescriptor(descriptor));
      if (Edge.isDescriptor(descriptor)) {
        return new KeepEdgeVisitor(parsingContext, parent::accept, setContext, annotationVisitor);
      }
      if (AnnotationConstants.UsesReflection.isDescriptor(descriptor)) {
        return new UsesReflectionVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstruct.isDescriptor(descriptor)) {
        return new UsesReflectionToConstructVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstruct.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToConstructContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstructAnnotated.isDescriptor(descriptor)) {
        return new UsesReflectionToConstructAnnotatedVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstructAnnotated
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToConstructAnnotated::isDescriptor,
            elementVisitor ->
                new UsesReflectionToConstructAnnotatedVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        KeepClassItemPattern.builder()
                            .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                            .build(),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessMethod.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessMethodVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessMethod.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToAccessMethodContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedMethod.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessAnnotatedMethodVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedMethod
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToAccessAnnotatedMethod::isDescriptor,
            elementVisitor ->
                new UsesReflectionToAccessAnnotatedMethodVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        KeepClassItemPattern.builder()
                            .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                            .build(),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessField.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessFieldVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessField.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToAccessFieldContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedField.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessAnnotatedFieldVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedField
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToAccessAnnotatedField::isDescriptor,
            elementVisitor ->
                new UsesReflectionToAccessAnnotatedFieldVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        KeepClassItemPattern.builder()
                            .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                            .build(),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadAnnotation.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToReadAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadClassAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadClassAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadClassAnnotation
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new UsesReflectionToReadClassAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadMethodAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadMethodAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadMethodAnnotation
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new UsesReflectionToReadMethodAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadConstructorAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadConstructorAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadConstructorAnnotation
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new UsesReflectionToReadConstructorAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadFieldAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadFieldAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadFieldAnnotation
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new UsesReflectionToReadFieldAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadClassName.isDescriptor(descriptor)) {
        return new UsesReflectionToReadClassNameVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                KeepClassItemPattern.builder()
                    .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                    .build(),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadClassName.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToReadClassName::isDescriptor,
            elementVisitor ->
                new UsesReflectionToReadClassNameVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        KeepClassItemPattern.builder()
                            .setClassNamePattern(KeepQualifiedClassNamePattern.exact(className))
                            .build(),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UnconditionallyKeep.isDescriptor(descriptor)) {
        return new UnconditionallyKeepClassVisitor(
            parsingContext, parent::accept, setContext, className, annotationVisitor);
      }
      if (ForApi.isDescriptor(descriptor)) {
        return new ForApiClassVisitor(
            parsingContext, parent::accept, setContext, className, annotationVisitor);
      }
      if (UsedByReflection.isDescriptor(descriptor)
          || AnnotationConstants.UsedByNative.isDescriptor(descriptor)) {
        return new UsedByReflectionClassVisitor(
            parsingContext, parent::accept, setContext, className, annotationVisitor);
      }
      if (AnnotationConstants.CheckRemoved.isDescriptor(descriptor)) {
        return new CheckRemovedClassVisitor(
            parsingContext,
            parent::accept,
            setContext,
            className,
            KeepCheckKind.REMOVED,
            annotationVisitor);
      }
      if (AnnotationConstants.CheckOptimizedOut.isDescriptor(descriptor)) {
        return new CheckRemovedClassVisitor(
            parsingContext,
            parent::accept,
            setContext,
            className,
            KeepCheckKind.OPTIMIZED_OUT,
            annotationVisitor);
      }
      return annotationVisitor;
    }

    private void setContext(KeepEdgeMetaInfo.Builder builder) {
      builder.setContextFromClassDescriptor(
          KeepEdgeReaderUtils.getDescriptorFromJavaType(className));
    }

    @Override
    public MethodVisitor visitMethod(
        int access, String name, String descriptor, String signature, String[] exceptions) {
      MethodVisitor methodVisitor =
          super.visitMethod(access, name, descriptor, signature, exceptions);
      if (readEmbedded) {
        return new KeepEdgeMethodVisitor(
            parsingContext, parent::accept, className, name, descriptor, methodVisitor);
      }
      return methodVisitor;
    }

    @Override
    public FieldVisitor visitField(
        int access, String name, String descriptor, String signature, Object value) {
      FieldVisitor fieldVisitor = super.visitField(access, name, descriptor, signature, value);
      if (readEmbedded) {
        return new KeepEdgeFieldVisitor(
            parsingContext, parent::accept, className, name, descriptor, fieldVisitor);
      }
      return fieldVisitor;
    }
  }

  private static class KeepEdgeMethodVisitor extends MethodVisitor {
    private final Parent<KeepDeclaration> parent;
    private final String className;
    private final String methodName;
    private final String methodDescriptor;
    private final MethodParsingContext parsingContext;

    KeepEdgeMethodVisitor(
        ClassParsingContext classParsingContext,
        Parent<KeepDeclaration> parent,
        String className,
        String methodName,
        String methodDescriptor,
        MethodVisitor methodVisitor) {
      super(ASM_VERSION, methodVisitor);
      this.parent = parent;
      this.className = className;
      this.methodName = methodName;
      this.methodDescriptor = methodDescriptor;
      this.parsingContext =
          new MethodParsingContext(classParsingContext, methodName, methodDescriptor);
    }

    private static KeepMemberItemPattern createMethodItemContext(
        String className,
        String methodName,
        String methodDescriptor,
        UserBindingsHelper bindingsHelper) {
      String returnTypeDescriptor = Type.getReturnType(methodDescriptor).getDescriptor();
      Type[] argumentTypes = Type.getArgumentTypes(methodDescriptor);
      KeepMethodParametersPattern.Builder builder = KeepMethodParametersPattern.builder();
      for (Type type : argumentTypes) {
        builder.addParameterTypePattern(KeepTypePattern.fromDescriptor(type.getDescriptor()));
      }
      KeepMethodReturnTypePattern returnTypePattern =
          "V".equals(returnTypeDescriptor)
              ? KeepMethodReturnTypePattern.voidType()
              : KeepMethodReturnTypePattern.fromType(
                  KeepTypePattern.fromDescriptor(returnTypeDescriptor));

      return KeepMemberItemPattern.builder()
          .setClassReference(classReferenceFromName(className, bindingsHelper))
          .setMemberPattern(
              KeepMethodPattern.builder()
                  .setNamePattern(KeepMethodNamePattern.exact(methodName))
                  .setReturnTypePattern(returnTypePattern)
                  .setParametersPattern(builder.build())
                  .build())
          .build();
    }

    private AnnotationParsingContext annotationParsingContext(String descriptor) {
      return parsingContext.annotation(descriptor);
    }

    @Override
    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(descriptor, visible);
      return createAnnotationVisitor(
          descriptor,
          visible,
          true,
          parent::accept,
          annotationParsingContext(descriptor),
          className,
          methodName,
          methodDescriptor,
          this::setContext,
          annotationVisitor);
    }

    public static AnnotationVisitor createAnnotationVisitor(
        String descriptor,
        boolean visible,
        boolean readEmbedded,
        Consumer<KeepDeclaration> parent,
        AnnotationParsingContext parsingContext,
        String className,
        String methodName,
        String methodDescriptor,
        Consumer<KeepEdgeMetaInfo.Builder> baseSetContext,
        AnnotationVisitor annotationVisitor) {
      // Skip any visible annotations as @KeepEdge is not runtime visible.
      if (visible) {
        return annotationVisitor;
      }
      if (!readEmbedded) {
        // Only the embedded annotations can be on methods.
        return annotationVisitor;
      }
      // Record the annotation package so KeepRuleExtractor can emit a matching -dontwarn rule.
      Consumer<KeepEdgeMetaInfo.Builder> setContext =
          baseSetContext.andThen(builder -> builder.setAnnotationPackageFromDescriptor(descriptor));
      if (Edge.isDescriptor(descriptor)) {
        return new KeepEdgeVisitor(parsingContext, parent::accept, setContext, annotationVisitor);
      }
      if (AnnotationConstants.UsesReflection.isDescriptor(descriptor)) {
        return new UsesReflectionVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstruct.isDescriptor(descriptor)) {
        return new UsesReflectionToConstructVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstruct.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToConstructContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstructAnnotated.isDescriptor(descriptor)) {
        return new UsesReflectionToConstructAnnotatedVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstructAnnotated
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToConstructAnnotated::isDescriptor,
            elementVisitor ->
                new UsesReflectionToConstructAnnotatedVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        createMethodItemContext(
                            className, methodName, methodDescriptor, bindingsHelper),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessMethod.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessMethodVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessMethod.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToAccessMethodContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedMethod.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessAnnotatedMethodVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedMethod
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToAccessAnnotatedMethod::isDescriptor,
            elementVisitor ->
                new UsesReflectionToAccessAnnotatedMethodVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        createMethodItemContext(
                            className, methodName, methodDescriptor, bindingsHelper),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessField.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessFieldVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessField.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToAccessFieldContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedField.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessAnnotatedFieldVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedField
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToAccessAnnotatedField::isDescriptor,
            elementVisitor ->
                new UsesReflectionToAccessAnnotatedFieldVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        createMethodItemContext(
                            className, methodName, methodDescriptor, bindingsHelper),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadAnnotation.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToReadAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadClassAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadClassAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadClassAnnotation
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new UsesReflectionToReadClassAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadMethodAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadMethodAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadMethodAnnotation
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new UsesReflectionToReadMethodAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadConstructorAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadConstructorAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadConstructorAnnotation
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new UsesReflectionToReadConstructorAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadFieldAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadFieldAnnotationVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadFieldAnnotation
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new UsesReflectionToReadFieldAnnotationContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadClassName.isDescriptor(descriptor)) {
        return new UsesReflectionToReadClassNameVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadClassName.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToReadClassName::isDescriptor,
            elementVisitor ->
                new UsesReflectionToReadClassNameVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        createMethodItemContext(
                            className, methodName, methodDescriptor, bindingsHelper),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UnconditionallyKeep.isDescriptor(descriptor)) {
        return new UnconditionallyKeepMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.ForApi.isDescriptor(descriptor)) {
        return new ForApiMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsedByReflection.isDescriptor(descriptor)
          || AnnotationConstants.UsedByNative.isDescriptor(descriptor)) {
        return new UsedByReflectionMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.CheckRemoved.isDescriptor(descriptor)) {
        return new CheckRemovedMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            KeepCheckKind.REMOVED,
            annotationVisitor);
      }
      if (AnnotationConstants.CheckOptimizedOut.isDescriptor(descriptor)) {
        return new CheckRemovedMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMethodItemContext(className, methodName, methodDescriptor, bindingsHelper),
            KeepCheckKind.OPTIMIZED_OUT,
            annotationVisitor);
      }
      return annotationVisitor;
    }

    private void setContext(KeepEdgeMetaInfo.Builder builder) {
      builder.setContextFromMethodDescriptor(
          KeepEdgeReaderUtils.getDescriptorFromJavaType(className), methodName, methodDescriptor);
    }
  }

  private static class KeepEdgeFieldVisitor extends FieldVisitor {
    private final Parent<KeepDeclaration> parent;
    private final String className;
    private final String fieldName;
    private final String fieldTypeDescriptor;
    private final FieldParsingContext parsingContext;

    KeepEdgeFieldVisitor(
        ClassParsingContext classParsingContext,
        Parent<KeepDeclaration> parent,
        String className,
        String fieldName,
        String fieldTypeDescriptor,
        FieldVisitor fieldVisitor) {
      super(ASM_VERSION, fieldVisitor);
      this.parent = parent;
      this.className = className;
      this.fieldName = fieldName;
      this.fieldTypeDescriptor = fieldTypeDescriptor;
      this.parsingContext =
          new FieldParsingContext(classParsingContext, fieldName, fieldTypeDescriptor);
    }

    private AnnotationParsingContext annotationParsingContext(String descriptor) {
      return parsingContext.annotation(descriptor);
    }

    private static KeepMemberItemPattern createMemberItemContext(
        String className,
        String fieldName,
        String fieldTypeDescriptor,
        UserBindingsHelper bindingsHelper) {
      KeepFieldTypePattern typePattern =
          KeepFieldTypePattern.fromType(KeepTypePattern.fromDescriptor(fieldTypeDescriptor));
      return KeepMemberItemPattern.builder()
          .setClassReference(classReferenceFromName(className, bindingsHelper))
          .setMemberPattern(
              KeepFieldPattern.builder()
                  .setNamePattern(KeepFieldNamePattern.exact(fieldName))
                  .setTypePattern(typePattern)
                  .build())
          .build();
    }

    private void setContext(KeepEdgeMetaInfo.Builder builder) {
      builder.setContextFromFieldDescriptor(
          KeepEdgeReaderUtils.getDescriptorFromJavaType(className), fieldName, fieldTypeDescriptor);
    }

    @Override
    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(descriptor, visible);
      return createAnnotationVisitor(
          descriptor,
          visible,
          true,
          parent::accept,
          annotationParsingContext(descriptor),
          className,
          fieldName,
          fieldTypeDescriptor,
          this::setContext,
          annotationVisitor);
    }

    public static AnnotationVisitor createAnnotationVisitor(
        String descriptor,
        boolean visible,
        boolean readEmbedded,
        Consumer<KeepDeclaration> parent,
        AnnotationParsingContext parsingContext,
        String className,
        String fieldName,
        String fieldTypeDescriptor,
        Consumer<KeepEdgeMetaInfo.Builder> baseSetContext,
        AnnotationVisitor annotationVisitor) {
      // Skip any visible annotations as @KeepEdge is not runtime visible.
      if (visible) {
        return annotationVisitor;
      }
      if (!readEmbedded) {
        // Only the embedded annotations can be on fields.
        return annotationVisitor;
      }
      // Record the annotation package so KeepRuleExtractor can emit a matching -dontwarn rule.
      Consumer<KeepEdgeMetaInfo.Builder> setContext =
          baseSetContext.andThen(builder -> builder.setAnnotationPackageFromDescriptor(descriptor));
      if (Edge.isDescriptor(descriptor)) {
        return new KeepEdgeVisitor(parsingContext, parent::accept, setContext, annotationVisitor);
      }
      if (AnnotationConstants.UsesReflection.isDescriptor(descriptor)) {
        return new UsesReflectionVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UnconditionallyKeep.isDescriptor(descriptor)) {
        return new UnconditionallyKeepMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (ForApi.isDescriptor(descriptor)) {
        return new ForApiMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (UsedByReflection.isDescriptor(descriptor)
          || AnnotationConstants.UsedByNative.isDescriptor(descriptor)) {
        return new UsedByReflectionMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstruct.isDescriptor(descriptor)) {
        return new UsesReflectionToConstructVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstruct.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToConstructContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstructAnnotated.isDescriptor(descriptor)) {
        return new UsesReflectionToConstructAnnotatedVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToConstructAnnotated
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToConstructAnnotated::isDescriptor,
            elementVisitor ->
                new UsesReflectionToConstructAnnotatedVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        createMemberItemContext(
                            className, fieldName, fieldTypeDescriptor, bindingsHelper),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessMethod.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessMethodVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessMethod.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToAccessMethodContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedMethod.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessAnnotatedMethodVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedMethod
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToAccessAnnotatedMethod::isDescriptor,
            elementVisitor ->
                new UsesReflectionToAccessAnnotatedMethodVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        createMemberItemContext(
                            className, fieldName, fieldTypeDescriptor, bindingsHelper),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessField.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessFieldVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessField.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new UsesReflectionToAccessFieldContainerVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedField.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessAnnotatedFieldVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToAccessAnnotatedField
          .isKotlinRepeatableContainerDescriptor(descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToAccessAnnotatedField::isDescriptor,
            elementVisitor ->
                new UsesReflectionToAccessAnnotatedFieldVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        createMemberItemContext(
                            className, fieldName, fieldTypeDescriptor, bindingsHelper),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadAnnotation.isDescriptor(descriptor)
          || AnnotationConstants.UsesReflectionToReadAnnotation
              .isKotlinRepeatableContainerDescriptor(descriptor)) {
        throw parsingContext.error(
            "Annotation @UsesReflectionToReadAnnotation cannot be used on fields");
      }
      if (AnnotationConstants.UsesReflectionToReadClassAnnotation.isDescriptor(descriptor)
          || AnnotationConstants.UsesReflectionToReadClassAnnotation
              .isKotlinRepeatableContainerDescriptor(descriptor)) {
        throw parsingContext.error(
            "Annotation @UsesReflectionToReadClassAnnotation cannot be used on fields");
      }
      if (AnnotationConstants.UsesReflectionToReadMethodAnnotation.isDescriptor(descriptor)
          || AnnotationConstants.UsesReflectionToReadMethodAnnotation
              .isKotlinRepeatableContainerDescriptor(descriptor)) {
        throw parsingContext.error(
            "Annotation @UsesReflectionToReadMethodAnnotation cannot be used on fields");
      }
      if (AnnotationConstants.UsesReflectionToReadConstructorAnnotation.isDescriptor(descriptor)
          || AnnotationConstants.UsesReflectionToReadConstructorAnnotation
              .isKotlinRepeatableContainerDescriptor(descriptor)) {
        throw parsingContext.error(
            "Annotation @UsesReflectionToReadConstructorAnnotation cannot be used on fields");
      }
      if (AnnotationConstants.UsesReflectionToReadFieldAnnotation.isDescriptor(descriptor)
          || AnnotationConstants.UsesReflectionToReadFieldAnnotation
              .isKotlinRepeatableContainerDescriptor(descriptor)) {
        throw parsingContext.error(
            "Annotation @UsesReflectionToReadFieldAnnotation cannot be used on fields");
      }
      if (AnnotationConstants.UsesReflectionToReadClassName.isDescriptor(descriptor)) {
        return new UsesReflectionToReadClassNameVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            annotationVisitor);
      }
      if (AnnotationConstants.UsesReflectionToReadClassName.isKotlinRepeatableContainerDescriptor(
          descriptor)) {
        return new RepeatableAnnotationContainerVisitor(
            parsingContext,
            AnnotationConstants.UsesReflectionToReadClassName::isDescriptor,
            elementVisitor ->
                new UsesReflectionToReadClassNameVisitor(
                    parsingContext,
                    parent::accept,
                    setContext,
                    bindingsHelper ->
                        createMemberItemContext(
                            className, fieldName, fieldTypeDescriptor, bindingsHelper),
                    elementVisitor),
            annotationVisitor);
      }
      if (AnnotationConstants.CheckRemoved.isDescriptor(descriptor)) {
        return new CheckRemovedMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            KeepCheckKind.REMOVED,
            annotationVisitor);
      }
      if (AnnotationConstants.CheckOptimizedOut.isDescriptor(descriptor)) {
        return new CheckRemovedMemberVisitor(
            parsingContext,
            parent::accept,
            setContext,
            bindingsHelper ->
                createMemberItemContext(className, fieldName, fieldTypeDescriptor, bindingsHelper),
            KeepCheckKind.OPTIMIZED_OUT,
            annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  // Interface for providing AST result(s) for a sub-tree back up to its parent.
  public interface Parent<T> {
    void accept(T result);
  }

  public static class UserBindingsHelper {
    private final KeepBindings.Builder builder = KeepBindings.builder();
    private final Map<String, KeepBindingSymbol> userNames = new HashMap<>();

    public boolean isUserBinding(KeepBindingSymbol symbol) {
      return userNames.get(symbol.toString()) == symbol;
    }

    public KeepBindingSymbol resolveUserBinding(String name) {
      return userNames.computeIfAbsent(name, builder::create);
    }

    public void defineUserBinding(String name, KeepItemPattern item) {
      builder.addBinding(resolveUserBinding(name), item);
    }

    public void replaceWithUserBinding(
        String name, KeepBindingReference replacedBinding, ParsingContext parsingContext) {
      if (isUserBinding(replacedBinding.getName())) {
        // The language currently disallows aliasing bindings, thus a binding cannot directly be
        // defined by a reference to another binding.
        throw parsingContext.error(
            "Invalid binding reference to '"
                + replacedBinding
                + "' in binding definition of '"
                + name
                + "'");
      }
      KeepItemPattern item = builder.deleteBinding(replacedBinding.getName());
      defineUserBinding(name, item);
    }

    public KeepClassBindingReference defineFreshClassBinding(KeepClassItemPattern itemPattern) {
      KeepBindingSymbol symbol = defineFreshBinding("CLASS", itemPattern);
      return KeepClassBindingReference.forClass(symbol);
    }

    public KeepMemberBindingReference defineFreshMemberBinding(KeepMemberItemPattern itemPattern) {
      KeepBindingSymbol symbol = defineFreshBinding("MEMBER", itemPattern);
      return KeepMemberBindingReference.forMember(symbol);
    }

    public KeepBindingReference defineFreshItemBinding(String name, KeepItemPattern itemPattern) {
      KeepBindingSymbol symbol = defineFreshBinding(name, itemPattern);
      return KeepBindingReference.forItem(symbol, itemPattern);
    }

    private KeepBindingSymbol defineFreshBinding(String name, KeepItemPattern item) {
      KeepBindingSymbol symbol = builder.generateFreshSymbol(name);
      builder.addBinding(symbol, item);
      return symbol;
    }

    public KeepItemPattern getItem(KeepBindingReference bindingReference) {
      return bindingReference.isClassType()
          ? getClassItem(bindingReference.asClassBindingReference())
          : getMemberItem(bindingReference.asMemberBindingReference());
    }

    public KeepClassItemPattern getClassItem(KeepClassBindingReference reference) {
      KeepItemPattern item = builder.getItemForBinding(reference.getName());
      assert item != null;
      return item.asClassItemPattern();
    }

    public KeepMemberItemPattern getMemberItem(KeepMemberBindingReference reference) {
      KeepItemPattern item = builder.getItemForBinding(reference.getName());
      assert item != null;
      return item.asMemberItemPattern();
    }

    public KeepClassItemPattern getClassItemForReference(KeepClassBindingReference itemReference) {
      return getItem(itemReference).asClassItemPattern();
    }

    public KeepBindings build() {
      return builder.build();
    }
  }

  private static class KeepEdgeVisitor extends AnnotationVisitorBase {

    private final ParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();

    KeepEdgeVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      addContext.accept(metaInfoBuilder);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (name.equals(Edge.description) && value instanceof String) {
        metaInfoBuilder.setDescription((String) value);
      }
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      PropertyParsingContext propertyParsingContext = parsingContext.property(name);
      if (name.equals(Edge.bindings)) {
        return new KeepBindingsVisitor(propertyParsingContext, bindingsHelper, annotationVisitor);
      }
      if (name.equals(Edge.preconditions)) {
        return new KeepPreconditionsVisitor(
            propertyParsingContext, builder::setPreconditions, bindingsHelper, annotationVisitor);
      }
      if (name.equals(Edge.consequences)) {
        return new KeepConsequencesVisitor(
            propertyParsingContext, builder::setConsequences, bindingsHelper, annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      parent.accept(
          builder.setMetaInfo(metaInfoBuilder.build()).setBindings(bindingsHelper.build()).build());
    }
  }

  /**
   * Parsing of @KeepForApi on a class context.
   *
   * <p>When used on a class context the annotation allows the member related content of a normal
   * item. This parser extends the base item visitor and throws an error if any class specific
   * properties are encountered.
   */
  private static class ForApiClassVisitor extends KeepItemVisitorBase {

    private final ParsingContext parsingContext;
    private final String className;
    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepConsequences.Builder consequences = KeepConsequences.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();

    ForApiClassVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        String className,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.className = className;
      this.parent = parent;
      addContext.accept(metaInfoBuilder);
      // The class context/holder is the annotated class.
      classDeclaration.tryParse(Item.className, className);
      // The default kind is to target the class and its members.
      setKind(ItemKind.CLASS_AND_MEMBERS);
    }

    @Override
    public UserBindingsHelper getBindingsHelper() {
      return bindingsHelper;
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (name.equals(Edge.description) && value instanceof String) {
        metaInfoBuilder.setDescription((String) value);
      }
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals(ForApi.additionalTargets)) {
        return new KeepConsequencesVisitor(
            parsingContext.property(name),
            additionalConsequences -> {
              additionalConsequences.forEachTarget(consequences::addTarget);
            },
            bindingsHelper,
            annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public boolean useBindingForClassAndMembers() {
      // KeepForApi targets should be disjunctive CLASS_AND_MEMBERS
      return false;
    }

    @Override
    public void visitEnd() {
      if (!getKind().isOnlyClass() && isDefaultMemberDeclaration()) {
        // If no member declarations have been made, set public & protected as the default.
        AnnotationVisitor v = visitArray(Item.memberAccess);
        v.visitEnum(null, MemberAccess.getDescriptor(), MemberAccess.PUBLIC);
        v.visitEnum(null, MemberAccess.getDescriptor(), MemberAccess.PROTECTED);
      }
      super.visitEnd();
      // Currently there is no way of changing constraints on KeepForApi.
      // Default constraints should retain the expected meta-data, such as signatures, annotations
      // exception-throws etc.
      KeepConstraints apiConstraints = KeepConstraints.all();

      // TODO(b/399021897): Remove temporary system property when @KeepForApi supports not retaining
      //  runtime invisible annotations.
      String unkeepInvisibleAnnotationsInKeepForApi =
          System.getProperty(
              "com.android.tools.r8.keepanno.unkeepInvisibleAnnotationsInKeepForApi");
      if (unkeepInvisibleAnnotationsInKeepForApi != null) {
        KeepConstraints.Builder constraintsBuilder = KeepConstraints.builder();
        for (KeepConstraint constraint : apiConstraints.getConstraints()) {
          if (constraint == KeepConstraint.annotationsAll()) {
            constraintsBuilder.add(KeepConstraint.annotationsAllWithRuntimeRetention());
          } else {
            assert constraint != KeepConstraint.annotationsAllWithClassRetention();
            constraintsBuilder.add(constraint);
          }
        }
        apiConstraints = constraintsBuilder.build();
      }

      Collection<KeepBindingReference> items = getItems();
      for (KeepBindingReference bindingReference : items) {
        KeepItemPattern item = bindingsHelper.getItem(bindingReference);
        KeepClassItemPattern classItemPattern = item.asClassItemPattern();
        if (classItemPattern == null) {
          assert item.isMemberItemPattern();
          KeepClassBindingReference classReference = item.asMemberItemPattern().getClassReference();
          classItemPattern = bindingsHelper.getClassItemForReference(classReference);
        }
        String descriptor = KeepEdgeReaderUtils.getDescriptorFromClassTypeName(className);
        String itemDescriptor = classItemPattern.getClassNamePattern().getExactDescriptor();
        if (!descriptor.equals(itemDescriptor)) {
          throw parsingContext.error("must reference its class context " + className);
        }
        if (classItemPattern.isMemberItemPattern() && items.size() == 1) {
          throw parsingContext.error("kind must include its class");
        }
        if (!classItemPattern.getInstanceOfPattern().isAny()) {
          throw parsingContext.error("cannot define an 'extends' pattern.");
        }
        consequences.addTarget(
            KeepTarget.builder()
                .setItemReference(bindingReference)
                .setConstraints(apiConstraints)
                .build());
      }
      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setConsequences(consequences.build())
              .build());
    }
  }

  /**
   * Parsing of @KeepForApi on a member context.
   *
   * <p>When used on a member context the annotation does not allow member related patterns.
   */
  private static class ForApiMemberVisitor extends AnnotationVisitorBase {

    private final ParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();
    private final KeepConsequences.Builder consequences = KeepConsequences.builder();

    ForApiMemberVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepMemberItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      addContext.accept(metaInfoBuilder);
      KeepMemberItemPattern context = contextBuilder.apply(bindingsHelper);
      KeepClassBindingReference classReference = context.getClassReference();
      consequences.addTarget(
          KeepTarget.builder()
              .setItemReference(bindingsHelper.defineFreshMemberBinding(context))
              .build());
      consequences.addTarget(KeepTarget.builder().setItemReference(classReference).build());
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (name.equals(Edge.description) && value instanceof String) {
        metaInfoBuilder.setDescription((String) value);
      } else {
        unhandledValue(name, value);
      }
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals(ForApi.additionalTargets)) {
        return new KeepConsequencesVisitor(
            parsingContext.property(name),
            additionalConsequences -> {
              additionalConsequences.forEachTarget(consequences::addTarget);
            },
            bindingsHelper,
            annotationVisitor);
      } else {
        unhandledArray(name);
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setConsequences(consequences.build())
              .build());
      super.visitEnd();
    }
  }

  public static class ConstraintDeclarationParser extends DeclarationParser<KeepConstraints> {
    private final ConstraintPropertiesParser constraintsParser;
    private final ArrayPropertyParser<
            KeepAnnotationPattern, AnnotationPatternParser.AnnotationProperty>
        annotationsParser;

    public ConstraintDeclarationParser(ParsingContext parsingContext) {
      constraintsParser = new ConstraintPropertiesParser(parsingContext);
      constraintsParser.setProperty(Target.constraints, ConstraintsProperty.CONSTRAINTS);
      constraintsParser.setProperty(Target.constraintAdditions, ConstraintsProperty.ADDITIONS);

      annotationsParser = new ArrayPropertyParser<>(parsingContext, AnnotationPatternParser::new);
      annotationsParser.setProperty(
          Target.constrainAnnotations, AnnotationPatternParser.AnnotationProperty.PATTERN);
      annotationsParser.setValueCheck(this::verifyAnnotationList);
    }

    private void verifyAnnotationList(
        List<KeepAnnotationPattern> annotationList, ParsingContext parsingContext) {
      if (annotationList.isEmpty()) {
        throw parsingContext.error("Expected non-empty array of annotation patterns");
      }
    }

    @Override
    List<Parser<?>> parsers() {
      return ImmutableList.of(constraintsParser, annotationsParser);
    }

    public KeepConstraints getValueOrDefault(KeepConstraints defaultValue) {
      return isDeclared() ? getValue() : defaultValue;
    }

    public KeepConstraints getValue() {
      if (isDefault()) {
        return null;
      }
      // If only the constraints are set then those are the constraints as is.
      if (annotationsParser.isDefault()) {
        assert constraintsParser.isDeclared();
        return constraintsParser.getValue();
      }
      KeepConstraints.Builder builder =
          KeepConstraints.builder()
              .applyIf(
                  constraintsParser.isDeclared(),
                  b -> {
                    // If constraints are set use it as the initial set.
                    b.copyFrom(constraintsParser.getValue());
                    assert b.verifyNoAnnotations();
                  },
                  // If only the annotations are set, add them as an extension of the defaults.
                  b -> b.copyFrom(KeepConstraints.defaultConstraints()));
      annotationsParser
          .getValue()
          .forEach(pattern -> builder.add(KeepConstraint.annotation(pattern)));
      return builder.build();
    }
  }

  /**
   * Parsing of @UsedByReflection or @UsedByNative on a class context.
   *
   * <p>When used on a class context the annotation allows the member related content of a normal
   * item. This parser extends the base item visitor and throws an error if any class specific
   * properties are encountered.
   */
  private static class UsedByReflectionClassVisitor extends KeepItemVisitorBase {

    private final ParsingContext parsingContext;
    private final String className;
    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepConsequences.Builder consequences = KeepConsequences.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();
    private final ConstraintDeclarationParser constraintsParser;

    UsedByReflectionClassVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        String className,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.className = className;
      this.parent = parent;
      addContext.accept(metaInfoBuilder);
      constraintsParser = new ConstraintDeclarationParser(parsingContext);
      // The class context/holder is the annotated class.
      classDeclaration.tryParse(Item.className, className);
    }

    @Override
    public UserBindingsHelper getBindingsHelper() {
      return bindingsHelper;
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (name.equals(Edge.description) && value instanceof String) {
        metaInfoBuilder.setDescription((String) value);
      }
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      PropertyParsingContext propertyParsingContext = parsingContext.property(name);
      if (name.equals(Edge.preconditions)) {
        return new KeepPreconditionsVisitor(
            propertyParsingContext, builder::setPreconditions, bindingsHelper, annotationVisitor);
      }
      if (name.equals(UsedByReflection.additionalTargets)) {
        return new KeepConsequencesVisitor(
            propertyParsingContext,
            additionalConsequences -> {
              additionalConsequences.forEachTarget(consequences::addTarget);
            },
            bindingsHelper,
            annotationVisitor);
      }
      AnnotationVisitor visitor =
          constraintsParser.tryParseArray(name, unused -> {}, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      return annotationVisitor;
    }

    @Override
    public boolean useBindingForClassAndMembers() {
      // When annotating a class with UsedByReflection and including member patterns, don't
      // require the member patterns to match to retain the class.
      return false;
    }

    @Override
    public void visitEnd() {
      if (getKind() == null && !isDefaultMemberDeclaration()) {
        // If no explict kind is set and member declarations have been made, keep the class too.
        visitEnum(null, Kind.getDescriptor(), Kind.CLASS_AND_MEMBERS);
      }
      super.visitEnd();
      for (KeepBindingReference bindingReference : getItems()) {
        verifyItemStructure(bindingReference);
        consequences.addTarget(
            KeepTarget.builder()
                .setItemReference(bindingReference)
                .setConstraints(
                    constraintsParser.getValueOrDefault(KeepConstraints.defaultConstraints()))
                .build());
      }
      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setConsequences(consequences.build())
              .build());
    }

    private void verifyItemStructure(KeepBindingReference bindingReference) {
      KeepItemPattern itemPattern = bindingsHelper.getItem(bindingReference);
      KeepClassItemPattern holderPattern =
          itemPattern.isClassItemPattern()
              ? itemPattern.asClassItemPattern()
              : bindingsHelper.getClassItemForReference(
                  itemPattern.asMemberItemPattern().getClassReference());
      String descriptor = KeepEdgeReaderUtils.getDescriptorFromClassTypeName(className);
      String itemDescriptor = holderPattern.getClassNamePattern().getExactDescriptor();
      if (!descriptor.equals(itemDescriptor)) {
        throw parsingContext.error("must reference its class context " + className);
      }
      if (!holderPattern.getInstanceOfPattern().isAny()) {
        throw parsingContext.error("cannot define an 'extends' pattern.");
      }
    }
  }

  /**
   * Parsing of @UsedByReflection or @UsedByNative on a member context.
   *
   * <p>When used on a member context the annotation does not allow member related patterns.
   */
  private static class UsedByReflectionMemberVisitor extends AnnotationVisitorBase {

    private final ParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final KeepMemberItemPattern context;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();
    private final KeepConsequences.Builder consequences = KeepConsequences.builder();
    private ItemKind kind = KeepEdgeReader.ItemKind.ONLY_MEMBERS;
    private final ConstraintDeclarationParser constraintsParser;

    UsedByReflectionMemberVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepMemberItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.context = contextBuilder.apply(bindingsHelper);
      addContext.accept(metaInfoBuilder);
      constraintsParser = new ConstraintDeclarationParser(parsingContext);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (name.equals(Edge.description) && value instanceof String) {
        metaInfoBuilder.setDescription((String) value);
      }
    }

    @Override
    public void visitEnum(String name, String descriptor, String value) {
      super.visitEnum(name, descriptor, value);
      if (!Kind.isDescriptor(descriptor)) {
        unhandledEnum(name, descriptor, value);
        return;
      }
      KeepEdgeReader.ItemKind kind = KeepEdgeReader.ItemKind.fromString(value);
      if (kind != null) {
        this.kind = kind;
      } else {
        unhandledEnum(name, descriptor, value);
      }
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      PropertyParsingContext propertyParsingContext = parsingContext.property(name);
      if (name.equals(Edge.preconditions)) {
        return new KeepPreconditionsVisitor(
            propertyParsingContext, builder::setPreconditions, bindingsHelper, annotationVisitor);
      }
      if (name.equals(UsedByReflection.additionalTargets)) {
        return new KeepConsequencesVisitor(
            propertyParsingContext,
            additionalConsequences -> {
              additionalConsequences.forEachTarget(consequences::addTarget);
            },
            bindingsHelper,
            annotationVisitor);
      }
      AnnotationVisitor visitor =
          constraintsParser.tryParseArray(name, unused -> {}, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      if (kind.isOnlyClass()) {
        throw parsingContext.error("kind must include its member");
      }
      KeepMemberItemPattern memberContext = context.asMemberItemPattern();
      KeepMemberBindingReference contextBinding =
          bindingsHelper.defineFreshMemberBinding(memberContext);
      validateConsistentKind(memberContext.getMemberPattern());
      consequences
          .applyIf(
              kind.includesClass(),
              b ->
                  b.addTarget(
                      KeepTarget.builder()
                          .setItemReference(memberContext.getClassReference())
                          .build()))
          .addTarget(
              KeepTarget.builder()
                  .setConstraints(
                      constraintsParser.getValueOrDefault(KeepConstraints.defaultConstraints()))
                  .setItemReference(contextBinding)
                  .build());
      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setConsequences(consequences.build())
              .build());
      super.visitEnd();
    }

    private void validateConsistentKind(KeepMemberPattern memberPattern) {
      if (memberPattern.isGeneralMember()) {
        throw parsingContext.error("Unexpected general pattern for context.");
      }
      if (memberPattern.isMethod() && !kind.includesMethod()) {
        throw parsingContext.error("Kind " + kind + " cannot be use when annotating a method");
      }
      if (memberPattern.isField() && !kind.includesField()) {
        throw parsingContext.error("Kind " + kind + " cannot be use when annotating a field");
      }
    }
  }

  private static class UsesReflectionVisitor extends AnnotationVisitorBase {

    private final ParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepPreconditions.Builder preconditions = KeepPreconditions.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();

    UsesReflectionVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      KeepItemPattern context = contextBuilder.apply(bindingsHelper);
      KeepBindingReference contextBinding =
          bindingsHelper.defineFreshItemBinding("CONTEXT", context);
      preconditions.addCondition(KeepCondition.builder().setItemReference(contextBinding).build());
      addContext.accept(metaInfoBuilder);
    }

    @Override
    public void visit(String name, Object value) {
      if (name.equals(Edge.description) && value instanceof String) {
        metaInfoBuilder.setDescription((String) value);
      }
      super.visit(name, value);
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      PropertyParsingContext propertyParsingContext = parsingContext.property(name);
      if (name.equals(AnnotationConstants.UsesReflection.value)) {
        return new KeepConsequencesVisitor(
            propertyParsingContext, builder::setConsequences, bindingsHelper, annotationVisitor);
      }
      if (name.equals(AnnotationConstants.UsesReflection.additionalPreconditions)) {
        return new KeepPreconditionsVisitor(
            propertyParsingContext,
            additionalPreconditions -> {
              additionalPreconditions.forEach(preconditions::addCondition);
            },
            bindingsHelper,
            annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setPreconditions(preconditions.build())
              .build());
      super.visitEnd();
    }
  }

  private static class UsesReflectionToConstructContainerVisitor extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    Consumer<KeepEdgeMetaInfo.Builder> addContext;
    Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToConstructContainerVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals("value")) {
        return new UsesReflectionForInstantiationsVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      super.visitEnd();
    }
  }

  private static class UsesReflectionForInstantiationsVisitor extends AnnotationVisitorBase {
    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    Consumer<KeepEdgeMetaInfo.Builder> addContext;
    Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    public UsesReflectionForInstantiationsVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (AnnotationConstants.UsesReflectionToConstruct.isDescriptor(descriptor)) {
        return new UsesReflectionToConstructVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToXXXVisitor extends AnnotationVisitorBase {

    protected static final String UNSPECIFIED_DESCRIPTOR = "Landroidx/annotation/keep/Unspecified;";
    private static final String UsesReflectionToXXXClassSelectionGroup = "class-selection";
    private static final String UsesReflectionToXXXClassConstant = "classConstant";
    private static final String UsesReflectionToXXXClassName = "className";
    private static final String UsesReflectionToXXXClassAnnotatedBySelectionGroup =
        "class-annotated-by-selection";
    private static final String UsesReflectionToXXXClassAnnotatedBy = "classAnnotatedBy";
    private static final String UsesReflectionToXXXClassAnnotatedByName = "classAnnotatedByName";
    private static final String UsesReflectionToXXXConstructorAnnotatedBySelectionGroup =
        "constructor-annotated-by-selection";
    private static final String UsesReflectionToXXXConstructorAnnotatedBy =
        "constructorAnnotatedBy";
    private static final String UsesReflectionToXXXConstructorAnnotatedByName =
        "constructorAnnotatedByName";
    private static final String UsesReflectionToXXXMethodAnnotatedBySelectionGroup =
        "method-annotated-by-selection";
    private static final String UsesReflectionToXXXMethodAnnotatedBy = "methodAnnotatedBy";
    private static final String UsesReflectionToXXXMethodAnnotatedByName = "methodAnnotatedByName";
    private static final String UsesReflectionToXXXFieldAnnotatedBySelectionGroup =
        "field-annotated-by-selection";
    private static final String UsesReflectionToXXXFieldAnnotatedBy = "fieldAnnotatedBy";
    private static final String UsesReflectionToXXXFieldAnnotatedByName = "fieldAnnotatedByName";
    private static final String UsesReflectionToXXXAnnotationSelectionGroup =
        "annotation-selection";
    private static final String UsesReflectionToXXXAnnotationConstant = "annotationConstant";
    private static final String UsesReflectionToXXXAnnotationName = "annotationName";
    private static final String UsesReflectionToXXXReturnSelectionGroup = "return-selection";
    private static final String UsesReflectionToXXXReturnType = "returnType";
    private static final String UsesReflectionToXXXReturnTypeName = "returnTypeName";
    private static final String UsesReflectionToXXXParametersSelectionGroup =
        "constructor-parameters";
    private static final String UsesReflectionToXXXParameterTypes = "parameterTypes";
    private static final String UsesReflectionToXXXParameterTypeNames = "parameterTypeNames";
    private static final String UsesReflectionToXXXFieldName = "fieldName";
    private static final String UsesReflectionToXXXFieldTypeSelectionGroup = "field-type-selection";
    private static final String UsesReflectionToXXXFieldType = "fieldType";
    private static final String UsesReflectionToXXXFieldTypeName = "fieldTypeName";
    // NOTE: includeSubclasses is currently not part of the annotation specification, however it
    // is still procesed if seen for testing until deciding on the final semantics for this.
    private static final String UsesReflectionToXXXIncludeSubclasses = "includeSubclasses";

    private static void checkNotAlreadySpecified(
        AnnotationParsingContext parsingContext,
        String selectionGroup,
        String selectedProperty,
        String name) {
      if (selectedProperty != null) {
        throw parsingContext
            .group(selectionGroup)
            .error(
                "Mutually exclusive properties: '"
                    + selectedProperty
                    + "' and '"
                    + name
                    + "' specified");
      }
    }

    private static class ConstantOrNameSelection<T> {

      private final AnnotationParsingContext parsingContext;
      private final String selectionGroup;
      private final String constantProperty;
      private final String nameProperty;
      private final Function<String, T> fromDescriptor;
      private final BiFunction<String, PropertyParsingContext, T> fromName;
      private String selectedProperty;
      private T pattern;

      ConstantOrNameSelection(
          AnnotationParsingContext parsingContext,
          String selectionGroup,
          String constantProperty,
          String nameProperty,
          Function<String, T> fromDescriptor,
          BiFunction<String, PropertyParsingContext, T> fromName) {
        this.parsingContext = parsingContext;
        this.selectionGroup = selectionGroup;
        this.constantProperty = constantProperty;
        this.nameProperty = nameProperty;
        this.fromDescriptor = fromDescriptor;
        this.fromName = fromName;
      }

      static ConstantOrNameSelection<KeepQualifiedClassNamePattern> forQualifiedName(
          AnnotationParsingContext parsingContext,
          String selectionGroup,
          String constantProperty,
          String nameProperty) {
        return new ConstantOrNameSelection<>(
            parsingContext,
            selectionGroup,
            constantProperty,
            nameProperty,
            KeepQualifiedClassNamePattern::exactFromDescriptor,
            (typeName, propertyContext) -> KeepQualifiedClassNamePattern.exact(typeName));
      }

      static ConstantOrNameSelection<KeepMethodReturnTypePattern> forReturnType(
          AnnotationParsingContext parsingContext,
          String selectionGroup,
          String constantProperty,
          String nameProperty) {
        return new ConstantOrNameSelection<>(
            parsingContext,
            selectionGroup,
            constantProperty,
            nameProperty,
            descriptor ->
                ("V".equals(descriptor) || "Lkotlin/Unit;".equals(descriptor))
                    ? KeepMethodReturnTypePattern.voidType()
                    : KeepMethodReturnTypePattern.fromType(
                        KeepTypePattern.fromDescriptor(descriptor)),
            (typeName, propertyContext) ->
                ("void".equals(typeName) || "kotlin.Unit".equals(typeName))
                    ? KeepMethodReturnTypePattern.voidType()
                    : KeepMethodReturnTypePattern.fromType(
                        KeepEdgeReaderUtils.typePatternFromString(
                            kotlinTypeToJavaType(typeName), propertyContext)));
      }

      static ConstantOrNameSelection<KeepFieldTypePattern> forFieldType(
          AnnotationParsingContext parsingContext,
          String selectionGroup,
          String constantProperty,
          String nameProperty) {
        return new ConstantOrNameSelection<>(
            parsingContext,
            selectionGroup,
            constantProperty,
            nameProperty,
            descriptor -> {
              if ("V".equals(descriptor)) {
                throw parsingContext
                    .property(constantProperty)
                    .error("Invalid field type descriptor: " + descriptor);
              }
              return KeepFieldTypePattern.fromType(KeepTypePattern.fromDescriptor(descriptor));
            },
            (typeName, propertyContext) -> {
              if ("void".equals(typeName)) {
                throw propertyContext.error("Invalid field type name: '" + typeName + "'");
              }
              return KeepFieldTypePattern.fromType(
                  KeepEdgeReaderUtils.typePatternFromString(
                      kotlinTypeToJavaType(typeName), propertyContext));
            });
      }

      boolean maybeVisit(String name, Object value) {
        if (name.equals(constantProperty) && value instanceof Type) {
          String descriptor = ((Type) value).getDescriptor();
          if (!UNSPECIFIED_DESCRIPTOR.equals(descriptor)) {
            checkNotAlreadySpecified(name);
            selectedProperty = name;
            pattern = fromDescriptor.apply(descriptor);
          }
          return true;
        }
        if (name.equals(nameProperty) && value instanceof String) {
          String typeName = (String) value;
          if (!typeName.isEmpty()) {
            checkNotAlreadySpecified(name);
            selectedProperty = name;
            pattern = fromName.apply(typeName, parsingContext.property(name));
          }
          return true;
        }
        return false;
      }

      private void checkNotAlreadySpecified(String name) {
        UsesReflectionToXXXVisitor.checkNotAlreadySpecified(
            parsingContext, selectionGroup, selectedProperty, name);
      }

      boolean isPresent() {
        return pattern != null;
      }

      boolean isSelectionByName() {
        return nameProperty.equals(selectedProperty);
      }

      T getOrDefault(T defaultValue) {
        return pattern != null ? pattern : defaultValue;
      }

      T getRequiredPattern() {
        if (pattern == null) {
          throw parsingContext
              .group(selectionGroup)
              .error(
                  "Expected one of '"
                      + constantProperty
                      + "' or '"
                      + nameProperty
                      + "' to be specified");
        }
        return pattern;
      }
    }

    private static class ParameterTypesSelection {

      private final AnnotationParsingContext parsingContext;
      private final String selectionGroup;
      private final String typesProperty;
      private final String typeNamesProperty;
      private String selectedProperty;
      private KeepMethodParametersPattern pattern;

      ParameterTypesSelection(
          AnnotationParsingContext parsingContext,
          String selectionGroup,
          String typesProperty,
          String typeNamesProperty) {
        this.parsingContext = parsingContext;
        this.selectionGroup = selectionGroup;
        this.typesProperty = typesProperty;
        this.typeNamesProperty = typeNamesProperty;
      }

      AnnotationVisitor maybeVisitArray(String name, AnnotationVisitor annotationVisitor) {
        if (name.equals(typesProperty)) {
          PropertyParsingContext propertyParsingContext = parsingContext.property(name);
          List<String> descriptors = new ArrayList<>();
          return new AnnotationVisitorBase(propertyParsingContext, annotationVisitor) {
            @Override
            public void visit(String elementName, Object value) {
              assert elementName == null;
              if (value instanceof String) {
                descriptors.add(getDescriptorFromClassInternalName((String) value));
              } else if (value instanceof Type) {
                descriptors.add(((Type) value).getDescriptor());
              } else {
                unhandledValue(elementName, value);
              }
              super.visit(elementName, value);
            }

            @Override
            public void visitEnd() {
              if (descriptors.size() != 1 || !UNSPECIFIED_DESCRIPTOR.equals(descriptors.get(0))) {
                checkNotAlreadySpecified(parsingContext, selectionGroup, selectedProperty, name);
                selectedProperty = name;
                KeepMethodParametersPattern.Builder builder = KeepMethodParametersPattern.builder();
                for (String descriptor : descriptors) {
                  if (UNSPECIFIED_DESCRIPTOR.equals(descriptor) || "V".equals(descriptor)) {
                    throw propertyParsingContext.error(
                        "Invalid parameter type descriptor: " + descriptor);
                  }
                  builder.addParameterTypePattern(KeepTypePattern.fromDescriptor(descriptor));
                }
                pattern = builder.build();
              }
              super.visitEnd();
            }
          };
        }
        if (name.equals(typeNamesProperty)) {
          PropertyParsingContext propertyParsingContext = parsingContext.property(name);
          List<String> typeNames = new ArrayList<>();
          return new AnnotationVisitorBase(propertyParsingContext, annotationVisitor) {
            @Override
            public void visit(String elementName, Object value) {
              assert elementName == null;
              if (value instanceof String) {
                typeNames.add((String) value);
              } else {
                unhandledValue(elementName, value);
              }
              super.visit(elementName, value);
            }

            @Override
            public void visitEnd() {
              if (typeNames.size() != 1 || !typeNames.get(0).isEmpty()) {
                checkNotAlreadySpecified(parsingContext, selectionGroup, selectedProperty, name);
                selectedProperty = name;
                KeepMethodParametersPattern.Builder builder = KeepMethodParametersPattern.builder();
                for (String rawName : typeNames) {
                  if (rawName.isEmpty() || "void".equals(rawName)) {
                    throw propertyParsingContext.error(
                        "Invalid parameter type name: '" + rawName + "'");
                  }
                  builder.addParameterTypePattern(
                      KeepEdgeReaderUtils.typePatternFromString(
                          kotlinTypeToJavaType(rawName), propertyParsingContext));
                }
                pattern = builder.build();
              }
              super.visitEnd();
            }
          };
        }
        return null;
      }

      KeepMethodParametersPattern getOrDefault(KeepMethodParametersPattern defaultValue) {
        return pattern != null ? pattern : defaultValue;
      }
    }

    protected final AnnotationParsingContext parsingContext;

    private final ConstantOrNameSelection<KeepQualifiedClassNamePattern> classSelection;
    private final ConstantOrNameSelection<KeepQualifiedClassNamePattern> classAnnotatedBySelection;
    private final ConstantOrNameSelection<KeepQualifiedClassNamePattern>
        constructorAnnotatedBySelection;
    private final ConstantOrNameSelection<KeepQualifiedClassNamePattern> methodAnnotatedBySelection;
    private final ConstantOrNameSelection<KeepQualifiedClassNamePattern> fieldAnnotatedBySelection;
    private final ConstantOrNameSelection<KeepQualifiedClassNamePattern> annotationSelection;
    private final ConstantOrNameSelection<KeepMethodReturnTypePattern> returnTypeSelection;
    private final ParameterTypesSelection parametersSelection;
    private final ConstantOrNameSelection<KeepFieldTypePattern> fieldTypeSelection;
    private KeepFieldNamePattern fieldName;
    protected boolean includeSubclasses = true;

    UsesReflectionToXXXVisitor(
        AnnotationParsingContext parsingContext, AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.classSelection =
          ConstantOrNameSelection.forQualifiedName(
              parsingContext,
              UsesReflectionToXXXClassSelectionGroup,
              UsesReflectionToXXXClassConstant,
              UsesReflectionToXXXClassName);
      this.classAnnotatedBySelection =
          ConstantOrNameSelection.forQualifiedName(
              parsingContext,
              UsesReflectionToXXXClassAnnotatedBySelectionGroup,
              UsesReflectionToXXXClassAnnotatedBy,
              UsesReflectionToXXXClassAnnotatedByName);
      this.constructorAnnotatedBySelection =
          ConstantOrNameSelection.forQualifiedName(
              parsingContext,
              UsesReflectionToXXXConstructorAnnotatedBySelectionGroup,
              UsesReflectionToXXXConstructorAnnotatedBy,
              UsesReflectionToXXXConstructorAnnotatedByName);
      this.methodAnnotatedBySelection =
          ConstantOrNameSelection.forQualifiedName(
              parsingContext,
              UsesReflectionToXXXMethodAnnotatedBySelectionGroup,
              UsesReflectionToXXXMethodAnnotatedBy,
              UsesReflectionToXXXMethodAnnotatedByName);
      this.fieldAnnotatedBySelection =
          ConstantOrNameSelection.forQualifiedName(
              parsingContext,
              UsesReflectionToXXXFieldAnnotatedBySelectionGroup,
              UsesReflectionToXXXFieldAnnotatedBy,
              UsesReflectionToXXXFieldAnnotatedByName);
      this.annotationSelection =
          ConstantOrNameSelection.forQualifiedName(
              parsingContext,
              UsesReflectionToXXXAnnotationSelectionGroup,
              UsesReflectionToXXXAnnotationConstant,
              UsesReflectionToXXXAnnotationName);
      this.returnTypeSelection =
          ConstantOrNameSelection.forReturnType(
              parsingContext,
              UsesReflectionToXXXReturnSelectionGroup,
              UsesReflectionToXXXReturnType,
              UsesReflectionToXXXReturnTypeName);
      this.parametersSelection =
          new ParameterTypesSelection(
              parsingContext,
              UsesReflectionToXXXParametersSelectionGroup,
              UsesReflectionToXXXParameterTypes,
              UsesReflectionToXXXParameterTypeNames);
      this.fieldTypeSelection =
          ConstantOrNameSelection.forFieldType(
              parsingContext,
              UsesReflectionToXXXFieldTypeSelectionGroup,
              UsesReflectionToXXXFieldType,
              UsesReflectionToXXXFieldTypeName);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToConstruct.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToConstructAnnotated.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToAccessMethod.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToAccessAnnotatedMethod.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToAccessField.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToAccessAnnotatedField.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToReadAnnotation.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToReadClassAnnotation.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToReadMethodAnnotation.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToReadConstructorAnnotation.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToReadFieldAnnotation.classSelectionGroup);
      assert UsesReflectionToXXXClassSelectionGroup.equals(
          UsesReflectionToReadClassName.classSelectionGroup);
      assert UsesReflectionToXXXClassConstant.equals(UsesReflectionToConstruct.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(
          UsesReflectionToConstructAnnotated.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(UsesReflectionToAccessMethod.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(
          UsesReflectionToAccessAnnotatedMethod.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(UsesReflectionToAccessField.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(
          UsesReflectionToAccessAnnotatedField.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(UsesReflectionToReadAnnotation.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(
          UsesReflectionToReadClassAnnotation.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(
          UsesReflectionToReadMethodAnnotation.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(
          UsesReflectionToReadConstructorAnnotation.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(
          UsesReflectionToReadFieldAnnotation.classConstant);
      assert UsesReflectionToXXXClassConstant.equals(UsesReflectionToReadClassName.classConstant);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToConstruct.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToConstructAnnotated.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToAccessMethod.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToAccessAnnotatedMethod.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToAccessField.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToAccessAnnotatedField.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToReadAnnotation.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToReadClassAnnotation.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToReadMethodAnnotation.className);
      assert UsesReflectionToXXXClassName.equals(
          UsesReflectionToReadConstructorAnnotation.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToReadFieldAnnotation.className);
      assert UsesReflectionToXXXClassName.equals(UsesReflectionToReadClassName.className);
      assert UsesReflectionToXXXClassAnnotatedBySelectionGroup.equals(
          UsesReflectionToConstructAnnotated.classAnnotatedBySelectionGroup);
      assert UsesReflectionToXXXClassAnnotatedBySelectionGroup.equals(
          UsesReflectionToAccessAnnotatedMethod.classAnnotatedBySelectionGroup);
      assert UsesReflectionToXXXClassAnnotatedBySelectionGroup.equals(
          UsesReflectionToAccessAnnotatedField.classAnnotatedBySelectionGroup);
      assert UsesReflectionToXXXClassAnnotatedBy.equals(
          UsesReflectionToConstructAnnotated.classAnnotatedBy);
      assert UsesReflectionToXXXClassAnnotatedBy.equals(
          UsesReflectionToAccessAnnotatedMethod.classAnnotatedBy);
      assert UsesReflectionToXXXClassAnnotatedBy.equals(
          UsesReflectionToAccessAnnotatedField.classAnnotatedBy);
      assert UsesReflectionToXXXClassAnnotatedByName.equals(
          UsesReflectionToConstructAnnotated.classAnnotatedByName);
      assert UsesReflectionToXXXClassAnnotatedByName.equals(
          UsesReflectionToAccessAnnotatedMethod.classAnnotatedByName);
      assert UsesReflectionToXXXClassAnnotatedByName.equals(
          UsesReflectionToAccessAnnotatedField.classAnnotatedByName);
      assert UsesReflectionToXXXConstructorAnnotatedBySelectionGroup.equals(
          UsesReflectionToConstructAnnotated.constructorAnnotatedBySelectionGroup);
      assert UsesReflectionToXXXConstructorAnnotatedBy.equals(
          UsesReflectionToConstructAnnotated.constructorAnnotatedBy);
      assert UsesReflectionToXXXConstructorAnnotatedByName.equals(
          UsesReflectionToConstructAnnotated.constructorAnnotatedByName);
      assert UsesReflectionToXXXMethodAnnotatedBySelectionGroup.equals(
          UsesReflectionToAccessAnnotatedMethod.methodAnnotatedBySelectionGroup);
      assert UsesReflectionToXXXMethodAnnotatedBy.equals(
          UsesReflectionToAccessAnnotatedMethod.methodAnnotatedBy);
      assert UsesReflectionToXXXMethodAnnotatedByName.equals(
          UsesReflectionToAccessAnnotatedMethod.methodAnnotatedByName);
      assert UsesReflectionToXXXFieldAnnotatedBySelectionGroup.equals(
          UsesReflectionToAccessAnnotatedField.fieldAnnotatedBySelectionGroup);
      assert UsesReflectionToXXXFieldAnnotatedBy.equals(
          UsesReflectionToAccessAnnotatedField.fieldAnnotatedBy);
      assert UsesReflectionToXXXFieldAnnotatedByName.equals(
          UsesReflectionToAccessAnnotatedField.fieldAnnotatedByName);
      assert UsesReflectionToXXXAnnotationSelectionGroup.equals(
          UsesReflectionToReadAnnotation.annotationSelectionGroup);
      assert UsesReflectionToXXXAnnotationSelectionGroup.equals(
          UsesReflectionToReadClassAnnotation.annotationSelectionGroup);
      assert UsesReflectionToXXXAnnotationSelectionGroup.equals(
          UsesReflectionToReadMethodAnnotation.annotationSelectionGroup);
      assert UsesReflectionToXXXAnnotationSelectionGroup.equals(
          UsesReflectionToReadConstructorAnnotation.annotationSelectionGroup);
      assert UsesReflectionToXXXAnnotationSelectionGroup.equals(
          UsesReflectionToReadFieldAnnotation.annotationSelectionGroup);
      assert UsesReflectionToXXXAnnotationConstant.equals(
          UsesReflectionToReadAnnotation.annotationConstant);
      assert UsesReflectionToXXXAnnotationConstant.equals(
          UsesReflectionToReadClassAnnotation.annotationConstant);
      assert UsesReflectionToXXXAnnotationConstant.equals(
          UsesReflectionToReadMethodAnnotation.annotationConstant);
      assert UsesReflectionToXXXAnnotationConstant.equals(
          UsesReflectionToReadConstructorAnnotation.annotationConstant);
      assert UsesReflectionToXXXAnnotationConstant.equals(
          UsesReflectionToReadFieldAnnotation.annotationConstant);
      assert UsesReflectionToXXXAnnotationName.equals(
          UsesReflectionToReadAnnotation.annotationName);
      assert UsesReflectionToXXXAnnotationName.equals(
          UsesReflectionToReadClassAnnotation.annotationName);
      assert UsesReflectionToXXXAnnotationName.equals(
          UsesReflectionToReadMethodAnnotation.annotationName);
      assert UsesReflectionToXXXAnnotationName.equals(
          UsesReflectionToReadConstructorAnnotation.annotationName);
      assert UsesReflectionToXXXAnnotationName.equals(
          UsesReflectionToReadFieldAnnotation.annotationName);
      assert UsesReflectionToXXXReturnSelectionGroup.equals(
          UsesReflectionToAccessMethod.returnSelectionGroup);
      assert UsesReflectionToXXXReturnSelectionGroup.equals(
          UsesReflectionToReadMethodAnnotation.returnSelectionGroup);
      assert UsesReflectionToXXXReturnType.equals(UsesReflectionToAccessMethod.returnType);
      assert UsesReflectionToXXXReturnType.equals(UsesReflectionToReadMethodAnnotation.returnType);
      assert UsesReflectionToXXXReturnTypeName.equals(UsesReflectionToAccessMethod.returnTypeName);
      assert UsesReflectionToXXXReturnTypeName.equals(
          UsesReflectionToReadMethodAnnotation.returnTypeName);
      assert UsesReflectionToXXXParametersSelectionGroup.equals(
          UsesReflectionToConstruct.constructorParametersGroup);
      assert UsesReflectionToXXXParametersSelectionGroup.equals(
          UsesReflectionToAccessMethod.constructorParametersGroup);
      assert UsesReflectionToXXXParametersSelectionGroup.equals(
          UsesReflectionToReadMethodAnnotation.constructorParametersGroup);
      assert UsesReflectionToXXXParametersSelectionGroup.equals(
          UsesReflectionToReadConstructorAnnotation.constructorParametersGroup);
      assert UsesReflectionToXXXParameterTypes.equals(UsesReflectionToConstruct.parameterTypes);
      assert UsesReflectionToXXXParameterTypes.equals(UsesReflectionToAccessMethod.parameterTypes);
      assert UsesReflectionToXXXParameterTypes.equals(
          UsesReflectionToReadMethodAnnotation.parameterTypes);
      assert UsesReflectionToXXXParameterTypes.equals(
          UsesReflectionToReadConstructorAnnotation.parameterTypes);
      assert UsesReflectionToXXXParameterTypeNames.equals(
          UsesReflectionToConstruct.parameterTypeNames);
      assert UsesReflectionToXXXParameterTypeNames.equals(
          UsesReflectionToAccessMethod.parameterTypeNames);
      assert UsesReflectionToXXXParameterTypeNames.equals(
          UsesReflectionToReadMethodAnnotation.parameterTypeNames);
      assert UsesReflectionToXXXParameterTypeNames.equals(
          UsesReflectionToReadConstructorAnnotation.parameterTypeNames);
      assert UsesReflectionToXXXFieldName.equals(UsesReflectionToAccessField.fieldName);
      assert UsesReflectionToXXXFieldName.equals(UsesReflectionToReadFieldAnnotation.fieldName);
      assert UsesReflectionToXXXFieldTypeSelectionGroup.equals(
          UsesReflectionToAccessField.fieldTypeSelectionGroup);
      assert UsesReflectionToXXXFieldTypeSelectionGroup.equals(
          UsesReflectionToReadFieldAnnotation.fieldTypeSelectionGroup);
      assert UsesReflectionToXXXFieldType.equals(UsesReflectionToAccessField.fieldType);
      assert UsesReflectionToXXXFieldType.equals(UsesReflectionToReadFieldAnnotation.fieldType);
      assert UsesReflectionToXXXFieldTypeName.equals(UsesReflectionToAccessField.fieldTypeName);
      assert UsesReflectionToXXXFieldTypeName.equals(
          UsesReflectionToReadFieldAnnotation.fieldTypeName);
    }

    protected boolean maybeVisitQualifiedName(String name, Object value) {
      return classSelection.maybeVisit(name, value);
    }

    protected boolean hasQualifiedName() {
      return classSelection.isPresent();
    }

    protected boolean maybeVisitClassAnnotatedBy(String name, Object value) {
      return classAnnotatedBySelection.maybeVisit(name, value);
    }

    protected boolean hasClassAnnotatedBy() {
      return classAnnotatedBySelection.isPresent();
    }

    protected KeepQualifiedClassNamePattern getRequiredClassAnnotatedByPattern() {
      return classAnnotatedBySelection.getRequiredPattern();
    }

    protected boolean maybeVisitConstructorAnnotatedBy(String name, Object value) {
      return constructorAnnotatedBySelection.maybeVisit(name, value);
    }

    protected boolean hasConstructorAnnotatedBy() {
      return constructorAnnotatedBySelection.isPresent();
    }

    protected KeepQualifiedClassNamePattern getRequiredConstructorAnnotatedByPattern() {
      return constructorAnnotatedBySelection.getRequiredPattern();
    }

    protected void checkHasClassOrConstructorAnnotatedBy() {
      if (!classAnnotatedBySelection.isPresent() && !constructorAnnotatedBySelection.isPresent()) {
        throw parsingContext.error(
            "Expected one of '"
                + UsesReflectionToXXXClassAnnotatedBy
                + "', '"
                + UsesReflectionToXXXClassAnnotatedByName
                + "', '"
                + UsesReflectionToXXXConstructorAnnotatedBy
                + "', or '"
                + UsesReflectionToXXXConstructorAnnotatedByName
                + "' to be specified");
      }
    }

    protected boolean maybeVisitMethodAnnotatedBy(String name, Object value) {
      return methodAnnotatedBySelection.maybeVisit(name, value);
    }

    protected KeepQualifiedClassNamePattern getRequiredMethodAnnotatedByPattern() {
      return methodAnnotatedBySelection.getRequiredPattern();
    }

    protected boolean maybeVisitFieldAnnotatedBy(String name, Object value) {
      return fieldAnnotatedBySelection.maybeVisit(name, value);
    }

    protected KeepQualifiedClassNamePattern getRequiredFieldAnnotatedByPattern() {
      return fieldAnnotatedBySelection.getRequiredPattern();
    }

    protected boolean maybeVisitAnnotation(String name, Object value) {
      return annotationSelection.maybeVisit(name, value);
    }

    protected boolean isAnnotationSelectionByName() {
      return annotationSelection.isSelectionByName();
    }

    protected KeepQualifiedClassNamePattern getAnnotationNamePattern() {
      return annotationSelection.getRequiredPattern();
    }

    protected boolean maybeVisitReturnType(String name, Object value) {
      return returnTypeSelection.maybeVisit(name, value);
    }

    protected KeepMethodReturnTypePattern getReturnTypePattern() {
      return returnTypeSelection.getOrDefault(KeepMethodReturnTypePattern.any());
    }

    protected AnnotationVisitor maybeVisitParameters(
        String name, AnnotationVisitor annotationVisitor) {
      return parametersSelection.maybeVisitArray(name, annotationVisitor);
    }

    protected KeepMethodParametersPattern getParametersPattern() {
      return parametersSelection.getOrDefault(KeepMethodParametersPattern.any());
    }

    protected boolean maybeVisitFieldName(String name, Object value) {
      if (name.equals(UsesReflectionToXXXFieldName) && value instanceof String) {
        String fieldNameValue = (String) value;
        if (!fieldNameValue.isEmpty()) {
          fieldName = KeepFieldNamePattern.exact(fieldNameValue);
        }
        return true;
      }
      return false;
    }

    protected KeepFieldNamePattern getFieldNamePattern() {
      return fieldName != null ? fieldName : KeepFieldNamePattern.any();
    }

    protected KeepFieldNamePattern getRequiredFieldNamePattern() {
      if (fieldName == null) {
        throw parsingContext
            .property(UsesReflectionToXXXFieldName)
            .error("Expected '" + UsesReflectionToXXXFieldName + "' to be specified");
      }
      return fieldName;
    }

    protected boolean maybeVisitFieldType(String name, Object value) {
      return fieldTypeSelection.maybeVisit(name, value);
    }

    protected KeepFieldTypePattern getFieldTypePattern() {
      return fieldTypeSelection.getOrDefault(KeepFieldTypePattern.any());
    }

    protected boolean maybeVisitIncludeSubclasses(String name, Object value) {
      if (name.equals(UsesReflectionToXXXIncludeSubclasses) && value instanceof Boolean) {
        includeSubclasses = (Boolean) value;
        return true;
      }
      return false;
    }

    protected KeepClassItemPattern getKeepClassItemPattern() {
      KeepQualifiedClassNamePattern qualifiedName = classSelection.getRequiredPattern();
      return KeepClassItemPattern.builder()
          .applyIf(
              includeSubclasses,
              b ->
                  b.setInstanceOfPattern(
                      KeepInstanceOfPattern.builder()
                          .classPattern(qualifiedName)
                          .setInclusive(true)
                          .build()),
              b ->
                  b.setClassPattern(
                      KeepClassPattern.builder().setClassNamePattern(qualifiedName).build()))
          .build();
    }

    protected KeepClassItemPattern getAnnotatedClassItemPattern() {
      return KeepClassItemPattern.builder()
          .applyIf(hasQualifiedName(), b -> b.copyFrom(getKeepClassItemPattern()))
          .applyIf(
              hasClassAnnotatedBy(),
              b ->
                  b.setAnnotatedByPattern(OptionalPattern.of(getRequiredClassAnnotatedByPattern())))
          .build();
    }
  }

  private static class RepeatableAnnotationContainerVisitor extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Predicate<String> isElementDescriptor;
    private final Function<AnnotationVisitor, AnnotationVisitor> createElementVisitor;

    RepeatableAnnotationContainerVisitor(
        AnnotationParsingContext parsingContext,
        Predicate<String> isElementDescriptor,
        Function<AnnotationVisitor, AnnotationVisitor> createElementVisitor,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.isElementDescriptor = isElementDescriptor;
      this.createElementVisitor = createElementVisitor;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals("value")) {
        return new AnnotationVisitorBase(parsingContext, annotationVisitor) {
          @Override
          public AnnotationVisitor visitAnnotation(String elementName, String descriptor) {
            AnnotationVisitor elementAnnotationVisitor =
                super.visitAnnotation(elementName, descriptor);
            assert elementName == null;
            if (isElementDescriptor.test(descriptor)) {
              return createElementVisitor.apply(elementAnnotationVisitor);
            }
            return elementAnnotationVisitor;
          }
        };
      }
      return annotationVisitor;
    }
  }

  private abstract static class UsesReflectionToAccessAnnotatedVisitorBase
      extends UsesReflectionToXXXVisitor {

    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepPreconditions.Builder preconditions = KeepPreconditions.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();

    UsesReflectionToAccessAnnotatedVisitorBase(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      KeepItemPattern context = contextBuilder.apply(bindingsHelper);
      KeepBindingReference contextBinding =
          bindingsHelper.defineFreshItemBinding("CONTEXT", context);
      preconditions.addCondition(KeepCondition.builder().setItemReference(contextBinding).build());
      addContext.accept(metaInfoBuilder);
    }

    protected abstract KeepMemberPattern buildMemberPattern();

    @Override
    public AnnotationVisitor visitArray(String name) {
      return unhandledArray(name);
    }

    @Override
    public void visitEnd() {
      KeepMemberPattern memberPattern = buildMemberPattern();
      KeepClassBindingReference classBinding =
          bindingsHelper.defineFreshClassBinding(getAnnotatedClassItemPattern());
      KeepMemberBindingReference memberBinding =
          bindingsHelper.defineFreshMemberBinding(
              KeepMemberItemPattern.builder()
                  .setClassReference(classBinding)
                  .setMemberPattern(memberPattern)
                  .build());

      KeepConsequences.Builder consequencesBuilder =
          KeepConsequences.builder()
              .addTarget(KeepTarget.builder().setItemReference(classBinding).build())
              .addTarget(KeepTarget.builder().setItemReference(memberBinding).build());

      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setPreconditions(preconditions.build())
              .setConsequences(consequencesBuilder.build())
              .build());

      super.visitEnd();
    }
  }

  private static class UsesReflectionToConstructAnnotatedVisitor
      extends UsesReflectionToAccessAnnotatedVisitorBase {

    UsesReflectionToConstructAnnotatedVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, parent, addContext, contextBuilder, annotationVisitor);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitClassAnnotatedBy(name, value)) {
        return;
      }
      if (maybeVisitConstructorAnnotatedBy(name, value)) {
        return;
      }
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      unhandledValue(name, value);
    }

    @Override
    protected KeepMemberPattern buildMemberPattern() {
      checkHasClassOrConstructorAnnotatedBy();
      KeepMethodPattern.Builder methodPatternBuilder =
          KeepMethodPattern.builder()
              .setNamePattern(KeepMethodNamePattern.instanceInitializer())
              .setParametersPattern(KeepMethodParametersPattern.any())
              .setReturnTypeVoid();
      if (hasConstructorAnnotatedBy()) {
        methodPatternBuilder.setAnnotatedByPattern(
            OptionalPattern.of(getRequiredConstructorAnnotatedByPattern()));
      }
      return methodPatternBuilder.build();
    }
  }

  private static class UsesReflectionToAccessAnnotatedMethodVisitor
      extends UsesReflectionToAccessAnnotatedVisitorBase {

    UsesReflectionToAccessAnnotatedMethodVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, parent, addContext, contextBuilder, annotationVisitor);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitMethodAnnotatedBy(name, value)) {
        return;
      }
      if (maybeVisitClassAnnotatedBy(name, value)) {
        return;
      }
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      unhandledValue(name, value);
    }

    @Override
    protected KeepMemberPattern buildMemberPattern() {
      return KeepMethodPattern.builder()
          .setAnnotatedByPattern(OptionalPattern.of(getRequiredMethodAnnotatedByPattern()))
          .setNamePattern(KeepMethodNamePattern.anyNonInitializer())
          .setParametersPattern(KeepMethodParametersPattern.any())
          .setReturnTypePattern(KeepMethodReturnTypePattern.any())
          .build();
    }
  }

  private static class UsesReflectionToAccessAnnotatedFieldVisitor
      extends UsesReflectionToAccessAnnotatedVisitorBase {

    UsesReflectionToAccessAnnotatedFieldVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, parent, addContext, contextBuilder, annotationVisitor);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitFieldAnnotatedBy(name, value)) {
        return;
      }
      if (maybeVisitClassAnnotatedBy(name, value)) {
        return;
      }
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      unhandledValue(name, value);
    }

    @Override
    protected KeepMemberPattern buildMemberPattern() {
      return KeepFieldPattern.builder()
          .setAnnotatedByPattern(OptionalPattern.of(getRequiredFieldAnnotatedByPattern()))
          .setNamePattern(KeepFieldNamePattern.any())
          .setTypePattern(KeepFieldTypePattern.any())
          .build();
    }
  }

  private static class UsesReflectionToConstructVisitor extends UsesReflectionToXXXVisitor {

    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepPreconditions.Builder preconditions = KeepPreconditions.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();

    UsesReflectionToConstructVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      KeepItemPattern context = contextBuilder.apply(bindingsHelper);
      KeepBindingReference contextBinding =
          bindingsHelper.defineFreshItemBinding("CONTEXT", context);
      preconditions.addCondition(KeepCondition.builder().setItemReference(contextBinding).build());
      addContext.accept(metaInfoBuilder);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      AnnotationVisitor visitor = maybeVisitParameters(name, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      KeepClassBindingReference classBinding =
          bindingsHelper.defineFreshClassBinding(getKeepClassItemPattern());
      KeepMemberBindingReference memberBinding =
          bindingsHelper.defineFreshMemberBinding(
              KeepMemberItemPattern.builder()
                  .setClassReference(classBinding)
                  .setMemberPattern(
                      KeepMethodPattern.builder()
                          .setNamePattern(KeepMethodNamePattern.instanceInitializer())
                          .setParametersPattern(getParametersPattern())
                          .setReturnTypeVoid()
                          .build())
                  .build());

      KeepConsequences.Builder consequencesBuilder =
          KeepConsequences.builder()
              .addTarget(KeepTarget.builder().setItemReference(classBinding).build())
              .addTarget(KeepTarget.builder().setItemReference(memberBinding).build());

      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setPreconditions(preconditions.build())
              .setConsequences(consequencesBuilder.build())
              .build());

      super.visitEnd();
    }
  }

  private static class UsesReflectionToAccessMethodContainerVisitor extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    Consumer<KeepEdgeMetaInfo.Builder> addContext;
    Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToAccessMethodContainerVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals("value")) {
        return new UsesReflectionToAccessMethodContainerElementVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
    }

    @Override
    public void visitEnd() {
      super.visitEnd();
    }
  }

  private static class UsesReflectionToAccessMethodContainerElementVisitor
      extends AnnotationVisitorBase {
    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    Consumer<KeepEdgeMetaInfo.Builder> addContext;
    Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    public UsesReflectionToAccessMethodContainerElementVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (AnnotationConstants.UsesReflectionToAccessMethod.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessMethodVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
    }
  }

  private static class UsesReflectionToAccessMethodVisitor extends UsesReflectionToXXXVisitor {

    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepPreconditions.Builder preconditions = KeepPreconditions.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();

    private KeepMethodNamePattern methodName;
    private KeepMethodNamePattern methodNameKotlinDefault;

    UsesReflectionToAccessMethodVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      KeepItemPattern context = contextBuilder.apply(bindingsHelper);
      KeepBindingReference contextBinding =
          bindingsHelper.defineFreshItemBinding("CONTEXT", context);
      preconditions.addCondition(KeepCondition.builder().setItemReference(contextBinding).build());
      addContext.accept(metaInfoBuilder);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      if (maybeVisitReturnType(name, value)) {
        return;
      }
      if (name.equals(UsesReflectionToAccessMethod.methodName) && value instanceof String) {
        methodName = KeepMethodNamePattern.exact((String) value);
        methodNameKotlinDefault = KeepMethodNamePattern.exact(value + "$default");
        return;
      }
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      AnnotationVisitor visitor = maybeVisitParameters(name, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      KeepMethodReturnTypePattern returnType = getReturnTypePattern();
      KeepClassBindingReference classBinding =
          bindingsHelper.defineFreshClassBinding(getKeepClassItemPattern());
      KeepMemberBindingReference memberBinding =
          bindingsHelper.defineFreshMemberBinding(
              KeepMemberItemPattern.builder()
                  .setClassReference(classBinding)
                  .setMemberPattern(
                      KeepMethodPattern.builder()
                          .setNamePattern(methodName)
                          .setParametersPattern(getParametersPattern())
                          .setReturnTypePattern(returnType)
                          .build())
                  .build());
      // Use a fresh class binding for the Kotlin $default method as otherwise this
      // method will be part of the required structure of the class matched. See test
      // KeepConjunctiveBindingsTest.
      KeepClassBindingReference classBindingForKotlinDefaultMethod =
          bindingsHelper.defineFreshClassBinding(getKeepClassItemPattern());
      KeepMemberBindingReference memberBindingKotlinDefault =
          bindingsHelper.defineFreshMemberBinding(
              KeepMemberItemPattern.builder()
                  .setClassReference(classBindingForKotlinDefaultMethod)
                  .setMemberPattern(
                      KeepMethodPattern.builder()
                          .setNamePattern(methodNameKotlinDefault)
                          // For the $default method keep any signature.
                          .setParametersPattern(KeepMethodParametersPattern.any())
                          .setReturnTypePattern(returnType)
                          .build())
                  .build());

      KeepConsequences.Builder consequencesBuilder =
          KeepConsequences.builder()
              .addTarget(KeepTarget.builder().setItemReference(classBinding).build())
              .addTarget(KeepTarget.builder().setItemReference(memberBinding).build())
              .addTarget(
                  KeepTarget.builder().setItemReference(classBindingForKotlinDefaultMethod).build())
              .addTarget(KeepTarget.builder().setItemReference(memberBindingKotlinDefault).build());

      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setPreconditions(preconditions.build())
              .setConsequences(consequencesBuilder.build())
              .build());

      super.visitEnd();
    }
  }

  private static class UsesReflectionToAccessFieldContainerVisitor extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToAccessFieldContainerVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals("value")) {
        return new UsesReflectionToAccessFieldContainerElementVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
    }

    @Override
    public void visitEnd() {
      super.visitEnd();
    }
  }

  private static class UsesReflectionToAccessFieldContainerElementVisitor
      extends AnnotationVisitorBase {
    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    Consumer<KeepEdgeMetaInfo.Builder> addContext;
    Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    public UsesReflectionToAccessFieldContainerElementVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (AnnotationConstants.UsesReflectionToAccessField.isDescriptor(descriptor)) {
        return new UsesReflectionToAccessFieldVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
    }
  }

  private static class UsesReflectionToAccessFieldVisitor extends UsesReflectionToXXXVisitor {

    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepPreconditions.Builder preconditions = KeepPreconditions.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();

    UsesReflectionToAccessFieldVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      KeepItemPattern context = contextBuilder.apply(bindingsHelper);
      KeepBindingReference contextBinding =
          bindingsHelper.defineFreshItemBinding("CONTEXT", context);
      preconditions.addCondition(KeepCondition.builder().setItemReference(contextBinding).build());
      addContext.accept(metaInfoBuilder);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      if (maybeVisitFieldName(name, value)) {
        return;
      }
      if (maybeVisitFieldType(name, value)) {
        return;
      }
    }

    @Override
    public void visitEnd() {
      KeepClassBindingReference classBinding =
          bindingsHelper.defineFreshClassBinding(getKeepClassItemPattern());
      KeepMemberBindingReference memberBinding =
          bindingsHelper.defineFreshMemberBinding(
              KeepMemberItemPattern.builder()
                  .setClassReference(classBinding)
                  .setMemberPattern(
                      KeepFieldPattern.builder()
                          .setNamePattern(getRequiredFieldNamePattern())
                          .setTypePattern(getFieldTypePattern())
                          .build())
                  .build());

      KeepConsequences.Builder consequencesBuilder =
          KeepConsequences.builder()
              .addTarget(KeepTarget.builder().setItemReference(classBinding).build())
              .addTarget(KeepTarget.builder().setItemReference(memberBinding).build());

      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setPreconditions(preconditions.build())
              .setConsequences(consequencesBuilder.build())
              .build());

      super.visitEnd();
    }
  }

  private static class UsesReflectionToReadAnnotationContainerVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadAnnotationContainerVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals("value")) {
        return new UsesReflectionToReadAnnotationContainerElementVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToReadAnnotationContainerElementVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadAnnotationContainerElementVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (AnnotationConstants.UsesReflectionToReadAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadAnnotationVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToReadClassAnnotationContainerVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadClassAnnotationContainerVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals("value")) {
        return new UsesReflectionToReadClassAnnotationContainerElementVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToReadClassAnnotationContainerElementVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadClassAnnotationContainerElementVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (AnnotationConstants.UsesReflectionToReadClassAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadClassAnnotationVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private abstract static class UsesReflectionToReadAnnotationVisitorBase
      extends UsesReflectionToXXXVisitor {

    protected final Parent<KeepEdge> parent;
    protected final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    protected final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadAnnotationVisitorBase(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      this.contextBuilder = contextBuilder;
      addContext.accept(metaInfoBuilder);
    }

    protected abstract void emitRetainAnnotationEdge(
        KeepQualifiedClassNamePattern annotationPattern,
        KeepEdgeMetaInfo metaInfo,
        KeepConstraints retainAnnotationConstraints);

    protected void emitRetainClassAnnotationEdge(
        KeepQualifiedClassNamePattern annotationPattern,
        KeepEdgeMetaInfo metaInfo,
        KeepConstraints retainAnnotationConstraints) {
      // Retain the runtime annotation on matching surviving classes without preventing
      // shrinking, optimization, obfuscation, or access modification of those classes.
      KeepClassItemPattern annotatedClassPattern =
          KeepClassItemPattern.builder()
              .applyIf(hasQualifiedName(), b -> b.copyFrom(getKeepClassItemPattern()))
              .setAnnotatedByPattern(OptionalPattern.of(annotationPattern))
              .build();
      UserBindingsHelper annotatedClassBindings = new UserBindingsHelper();
      KeepBindingReference annotatedClassContext =
          annotatedClassBindings.defineFreshItemBinding(
              "CONTEXT", contextBuilder.apply(annotatedClassBindings));
      KeepClassBindingReference annotatedClassClassBinding =
          annotatedClassBindings.defineFreshClassBinding(annotatedClassPattern);
      parent.accept(
          KeepEdge.builder()
              .setMetaInfo(metaInfo)
              .setBindings(annotatedClassBindings.build())
              .setPreconditions(
                  KeepPreconditions.builder()
                      .addCondition(
                          KeepCondition.builder().setItemReference(annotatedClassContext).build())
                      .build())
              .setConsequences(
                  KeepConsequences.builder()
                      .addTarget(
                          KeepTarget.builder()
                              .setItemReference(annotatedClassClassBinding)
                              .setConstraints(retainAnnotationConstraints)
                              .build())
                      .build())
              .build());
    }

    protected void emitRetainMemberAnnotationEdge(
        KeepMemberPattern memberPattern,
        KeepEdgeMetaInfo metaInfo,
        KeepConstraints retainAnnotationConstraints) {
      // Retain the runtime annotation on matching surviving members without preventing
      // shrinking, optimization, obfuscation, or access modification of those classes or members.
      KeepClassItemPattern targetClassPattern =
          !hasQualifiedName() ? KeepClassItemPattern.any() : getKeepClassItemPattern();
      UserBindingsHelper annotatedMemberBindings = new UserBindingsHelper();
      KeepBindingReference annotatedMemberContext =
          annotatedMemberBindings.defineFreshItemBinding(
              "CONTEXT", contextBuilder.apply(annotatedMemberBindings));
      KeepClassBindingReference annotatedMemberClassBinding =
          annotatedMemberBindings.defineFreshClassBinding(targetClassPattern);
      KeepMemberBindingReference annotatedMemberBinding =
          annotatedMemberBindings.defineFreshMemberBinding(
              KeepMemberItemPattern.builder()
                  .setClassReference(annotatedMemberClassBinding)
                  .setMemberPattern(memberPattern)
                  .build());
      parent.accept(
          KeepEdge.builder()
              .setMetaInfo(metaInfo)
              .setBindings(annotatedMemberBindings.build())
              .setPreconditions(
                  KeepPreconditions.builder()
                      .addCondition(
                          KeepCondition.builder().setItemReference(annotatedMemberContext).build())
                      .build())
              .setConsequences(
                  KeepConsequences.builder()
                      .addTarget(
                          KeepTarget.builder()
                              .setItemReference(annotatedMemberBinding)
                              .setConstraints(retainAnnotationConstraints)
                              .build())
                      .build())
              .build());
    }

    @Override
    public void visitEnd() {
      KeepQualifiedClassNamePattern annotationPattern = getAnnotationNamePattern();
      KeepEdgeMetaInfo metaInfo = metaInfoBuilder.build();
      KeepConstraints retainAnnotationConstraints =
          KeepConstraints.builder()
              .add(
                  KeepConstraint.annotation(
                      KeepAnnotationPattern.builder()
                          .setNamePattern(annotationPattern)
                          .addRetentionPolicy(RetentionPolicy.RUNTIME)
                          .build()))
              .add(KeepConstraint.annotationDefault())
              .build();
      emitRetainAnnotationEdge(annotationPattern, metaInfo, retainAnnotationConstraints);

      // Keep the annotation class (@interface) itself alive so AnnotationRemover does not
      // prune it as an unreferenced annotation type (preserving its name when annotationName is
      // used, while allowing obfuscation when annotationConstant is used).
      KeepConstraints annotationClassConstraints =
          KeepConstraints.builder()
              .add(KeepConstraint.lookup())
              .applyIf(isAnnotationSelectionByName(), b -> b.add(KeepConstraint.name()))
              .build();
      UserBindingsHelper annotationClassBindings = new UserBindingsHelper();
      KeepBindingReference annotationClassContext =
          annotationClassBindings.defineFreshItemBinding(
              "CONTEXT", contextBuilder.apply(annotationClassBindings));
      KeepClassBindingReference annotationClassBinding =
          annotationClassBindings.defineFreshClassBinding(
              KeepClassItemPattern.builder()
                  .setClassPattern(KeepClassPattern.fromName(annotationPattern))
                  .build());
      parent.accept(
          KeepEdge.builder()
              .setMetaInfo(metaInfo)
              .setBindings(annotationClassBindings.build())
              .setPreconditions(
                  KeepPreconditions.builder()
                      .addCondition(
                          KeepCondition.builder().setItemReference(annotationClassContext).build())
                      .build())
              .setConsequences(
                  KeepConsequences.builder()
                      .addTarget(
                          KeepTarget.builder()
                              .setItemReference(annotationClassBinding)
                              .setConstraints(annotationClassConstraints)
                              .build())
                      .build())
              .build());

      super.visitEnd();
    }
  }

  private static class UsesReflectionToReadAnnotationVisitor
      extends UsesReflectionToReadAnnotationVisitorBase {

    UsesReflectionToReadAnnotationVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, parent, addContext, contextBuilder, annotationVisitor);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitAnnotation(name, value)) {
        return;
      }
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      unhandledValue(name, value);
    }

    @Override
    protected void emitRetainAnnotationEdge(
        KeepQualifiedClassNamePattern annotationPattern,
        KeepEdgeMetaInfo metaInfo,
        KeepConstraints retainAnnotationConstraints) {
      emitRetainClassAnnotationEdge(annotationPattern, metaInfo, retainAnnotationConstraints);
      emitRetainMemberAnnotationEdge(
          KeepMemberPattern.memberBuilder()
              .setAnnotatedByPattern(OptionalPattern.of(annotationPattern))
              .build(),
          metaInfo,
          retainAnnotationConstraints);
    }
  }

  private static class UsesReflectionToReadClassAnnotationVisitor
      extends UsesReflectionToReadAnnotationVisitorBase {

    UsesReflectionToReadClassAnnotationVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, parent, addContext, contextBuilder, annotationVisitor);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitAnnotation(name, value)) {
        return;
      }
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      unhandledValue(name, value);
    }

    @Override
    protected void emitRetainAnnotationEdge(
        KeepQualifiedClassNamePattern annotationPattern,
        KeepEdgeMetaInfo metaInfo,
        KeepConstraints retainAnnotationConstraints) {
      emitRetainClassAnnotationEdge(annotationPattern, metaInfo, retainAnnotationConstraints);
    }
  }

  private static class UsesReflectionToReadMethodAnnotationContainerVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadMethodAnnotationContainerVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals("value")) {
        return new UsesReflectionToReadMethodAnnotationContainerElementVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToReadMethodAnnotationContainerElementVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadMethodAnnotationContainerElementVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (AnnotationConstants.UsesReflectionToReadMethodAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadMethodAnnotationVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToReadMethodAnnotationVisitor
      extends UsesReflectionToReadAnnotationVisitorBase {

    private KeepMethodNamePattern methodName = KeepMethodNamePattern.anyNonInitializer();

    UsesReflectionToReadMethodAnnotationVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, parent, addContext, contextBuilder, annotationVisitor);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitAnnotation(name, value)) {
        return;
      }
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      if (maybeVisitReturnType(name, value)) {
        return;
      }
      if (name.equals(UsesReflectionToReadMethodAnnotation.methodName) && value instanceof String) {
        String methodNameValue = (String) value;
        if (!methodNameValue.isEmpty()) {
          if (methodNameValue.indexOf('<') >= 0 || methodNameValue.indexOf('>') >= 0) {
            throw parsingContext
                .property(UsesReflectionToReadMethodAnnotation.methodName)
                .error("Method name cannot be '" + methodNameValue + "'");
          }
          methodName = KeepMethodNamePattern.exact(methodNameValue);
        }
        return;
      }
      unhandledValue(name, value);
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      AnnotationVisitor visitor = maybeVisitParameters(name, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      return annotationVisitor;
    }

    @Override
    protected void emitRetainAnnotationEdge(
        KeepQualifiedClassNamePattern annotationPattern,
        KeepEdgeMetaInfo metaInfo,
        KeepConstraints retainAnnotationConstraints) {
      // Retain the runtime annotation on matching surviving non-constructor methods without
      // preventing shrinking, optimization, obfuscation, or access modification of those classes
      // or methods.
      KeepClassItemPattern targetClassPattern =
          !hasQualifiedName() ? KeepClassItemPattern.any() : getKeepClassItemPattern();
      UserBindingsHelper annotatedMethodBindings = new UserBindingsHelper();
      KeepBindingReference annotatedMethodContext =
          annotatedMethodBindings.defineFreshItemBinding(
              "CONTEXT", contextBuilder.apply(annotatedMethodBindings));
      KeepClassBindingReference annotatedMethodClassBinding =
          annotatedMethodBindings.defineFreshClassBinding(targetClassPattern);
      KeepMemberBindingReference annotatedMethodMemberBinding =
          annotatedMethodBindings.defineFreshMemberBinding(
              KeepMemberItemPattern.builder()
                  .setClassReference(annotatedMethodClassBinding)
                  .setMemberPattern(
                      KeepMethodPattern.builder()
                          .setAnnotatedByPattern(OptionalPattern.of(annotationPattern))
                          .setNamePattern(methodName)
                          .setParametersPattern(getParametersPattern())
                          .setReturnTypePattern(getReturnTypePattern())
                          .build())
                  .build());
      parent.accept(
          KeepEdge.builder()
              .setMetaInfo(metaInfo)
              .setBindings(annotatedMethodBindings.build())
              .setPreconditions(
                  KeepPreconditions.builder()
                      .addCondition(
                          KeepCondition.builder().setItemReference(annotatedMethodContext).build())
                      .build())
              .setConsequences(
                  KeepConsequences.builder()
                      .addTarget(
                          KeepTarget.builder()
                              .setItemReference(annotatedMethodMemberBinding)
                              .setConstraints(retainAnnotationConstraints)
                              .build())
                      .build())
              .build());
    }
  }

  private static class UsesReflectionToReadConstructorAnnotationContainerVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadConstructorAnnotationContainerVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals("value")) {
        return new UsesReflectionToReadConstructorAnnotationContainerElementVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToReadConstructorAnnotationContainerElementVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadConstructorAnnotationContainerElementVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (AnnotationConstants.UsesReflectionToReadConstructorAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadConstructorAnnotationVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToReadConstructorAnnotationVisitor
      extends UsesReflectionToReadAnnotationVisitorBase {

    UsesReflectionToReadConstructorAnnotationVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, parent, addContext, contextBuilder, annotationVisitor);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitAnnotation(name, value)) {
        return;
      }
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      unhandledValue(name, value);
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      AnnotationVisitor visitor = maybeVisitParameters(name, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      return annotationVisitor;
    }

    @Override
    protected void emitRetainAnnotationEdge(
        KeepQualifiedClassNamePattern annotationPattern,
        KeepEdgeMetaInfo metaInfo,
        KeepConstraints retainAnnotationConstraints) {
      // Retain the runtime annotation on matching surviving constructors without preventing
      // shrinking, optimization, obfuscation, or access modification of those classes or
      // constructors.
      KeepClassItemPattern targetClassPattern =
          !hasQualifiedName() ? KeepClassItemPattern.any() : getKeepClassItemPattern();
      UserBindingsHelper annotatedConstructorBindings = new UserBindingsHelper();
      KeepBindingReference annotatedConstructorContext =
          annotatedConstructorBindings.defineFreshItemBinding(
              "CONTEXT", contextBuilder.apply(annotatedConstructorBindings));
      KeepClassBindingReference annotatedConstructorClassBinding =
          annotatedConstructorBindings.defineFreshClassBinding(targetClassPattern);
      KeepMemberBindingReference annotatedConstructorMemberBinding =
          annotatedConstructorBindings.defineFreshMemberBinding(
              KeepMemberItemPattern.builder()
                  .setClassReference(annotatedConstructorClassBinding)
                  .setMemberPattern(
                      KeepMethodPattern.builder()
                          .setAnnotatedByPattern(OptionalPattern.of(annotationPattern))
                          .setNamePattern(KeepMethodNamePattern.instanceInitializer())
                          .setParametersPattern(getParametersPattern())
                          .setReturnTypeVoid()
                          .build())
                  .build());
      parent.accept(
          KeepEdge.builder()
              .setMetaInfo(metaInfo)
              .setBindings(annotatedConstructorBindings.build())
              .setPreconditions(
                  KeepPreconditions.builder()
                      .addCondition(
                          KeepCondition.builder()
                              .setItemReference(annotatedConstructorContext)
                              .build())
                      .build())
              .setConsequences(
                  KeepConsequences.builder()
                      .addTarget(
                          KeepTarget.builder()
                              .setItemReference(annotatedConstructorMemberBinding)
                              .setConstraints(retainAnnotationConstraints)
                              .build())
                      .build())
              .build());
    }
  }

  private static class UsesReflectionToReadFieldAnnotationContainerVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadFieldAnnotationContainerVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      if (name.equals("value")) {
        return new UsesReflectionToReadFieldAnnotationContainerElementVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToReadFieldAnnotationContainerElementVisitor
      extends AnnotationVisitorBase {

    private final AnnotationParsingContext parsingContext;
    private final Parent<KeepEdge> parent;
    private final Consumer<KeepEdgeMetaInfo.Builder> addContext;
    private final Function<UserBindingsHelper, KeepItemPattern> contextBuilder;

    UsesReflectionToReadFieldAnnotationContainerElementVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.addContext = addContext;
      this.contextBuilder = contextBuilder;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (AnnotationConstants.UsesReflectionToReadFieldAnnotation.isDescriptor(descriptor)) {
        return new UsesReflectionToReadFieldAnnotationVisitor(
            parsingContext, parent, addContext, contextBuilder, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class UsesReflectionToReadFieldAnnotationVisitor
      extends UsesReflectionToReadAnnotationVisitorBase {

    UsesReflectionToReadFieldAnnotationVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, parent, addContext, contextBuilder, annotationVisitor);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitAnnotation(name, value)) {
        return;
      }
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      if (maybeVisitFieldName(name, value)) {
        return;
      }
      if (maybeVisitFieldType(name, value)) {
        return;
      }
      unhandledValue(name, value);
    }

    @Override
    protected void emitRetainAnnotationEdge(
        KeepQualifiedClassNamePattern annotationPattern,
        KeepEdgeMetaInfo metaInfo,
        KeepConstraints retainAnnotationConstraints) {
      // Retain the runtime annotation on matching surviving fields without preventing shrinking,
      // optimization, obfuscation, or access modification of those classes or fields.
      KeepClassItemPattern targetClassPattern =
          !hasQualifiedName() ? KeepClassItemPattern.any() : getKeepClassItemPattern();
      UserBindingsHelper annotatedFieldBindings = new UserBindingsHelper();
      KeepBindingReference annotatedFieldContext =
          annotatedFieldBindings.defineFreshItemBinding(
              "CONTEXT", contextBuilder.apply(annotatedFieldBindings));
      KeepClassBindingReference annotatedFieldClassBinding =
          annotatedFieldBindings.defineFreshClassBinding(targetClassPattern);
      KeepMemberBindingReference annotatedFieldMemberBinding =
          annotatedFieldBindings.defineFreshMemberBinding(
              KeepMemberItemPattern.builder()
                  .setClassReference(annotatedFieldClassBinding)
                  .setMemberPattern(
                      KeepFieldPattern.builder()
                          .setAnnotatedByPattern(OptionalPattern.of(annotationPattern))
                          .setNamePattern(getFieldNamePattern())
                          .setTypePattern(getFieldTypePattern())
                          .build())
                  .build());
      parent.accept(
          KeepEdge.builder()
              .setMetaInfo(metaInfo)
              .setBindings(annotatedFieldBindings.build())
              .setPreconditions(
                  KeepPreconditions.builder()
                      .addCondition(
                          KeepCondition.builder().setItemReference(annotatedFieldContext).build())
                      .build())
              .setConsequences(
                  KeepConsequences.builder()
                      .addTarget(
                          KeepTarget.builder()
                              .setItemReference(annotatedFieldMemberBinding)
                              .setConstraints(retainAnnotationConstraints)
                              .build())
                      .build())
              .build());
    }
  }

  private static class UsesReflectionToReadClassNameVisitor extends UsesReflectionToXXXVisitor {

    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepPreconditions.Builder preconditions = KeepPreconditions.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();

    UsesReflectionToReadClassNameVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      KeepItemPattern context = contextBuilder.apply(bindingsHelper);
      KeepBindingReference contextBinding =
          bindingsHelper.defineFreshItemBinding("CONTEXT", context);
      preconditions.addCondition(KeepCondition.builder().setItemReference(contextBinding).build());
      addContext.accept(metaInfoBuilder);
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (maybeVisitQualifiedName(name, value)) {
        return;
      }
      if (maybeVisitIncludeSubclasses(name, value)) {
        return;
      }
      unhandledValue(name, value);
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      return unhandledArray(name);
    }

    @Override
    public void visitEnd() {
      KeepClassBindingReference classBinding =
          bindingsHelper.defineFreshClassBinding(getKeepClassItemPattern());
      KeepConsequences.Builder consequencesBuilder =
          KeepConsequences.builder()
              .addTarget(
                  KeepTarget.builder()
                      .setItemReference(classBinding)
                      .setConstraints(KeepConstraints.builder().add(KeepConstraint.name()).build())
                      .build());

      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setPreconditions(preconditions.build())
              .setConsequences(consequencesBuilder.build())
              .build());

      super.visitEnd();
    }
  }

  private static class UnconditionallyKeepClassVisitor extends AnnotationVisitorBase {

    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();
    private final KeepConsequences.Builder consequences = KeepConsequences.builder();

    UnconditionallyKeepClassVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        String className,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      addContext.accept(metaInfoBuilder);
      KeepClassBindingReference kotlinMetadataBinding =
          bindingsHelper.defineFreshClassBinding(
              KeepClassItemPattern.builder()
                  .setClassPattern(KeepClassPattern.exact(className))
                  .build());
      consequences.addTarget(KeepTarget.builder().setItemReference(kotlinMetadataBinding).build());
    }

    @Override
    public void visitEnd() {
      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setConsequences(consequences.build())
              .build());
      super.visitEnd();
    }
  }

  private static class UnconditionallyKeepMemberVisitor extends AnnotationVisitorBase {

    private final Parent<KeepEdge> parent;
    private final KeepEdge.Builder builder = KeepEdge.builder();
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();
    private final KeepConsequences.Builder consequences = KeepConsequences.builder();

    UnconditionallyKeepMemberVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepEdge> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepMemberItemPattern> contextBuilder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      addContext.accept(metaInfoBuilder);
      KeepMemberItemPattern context = contextBuilder.apply(bindingsHelper);
      KeepClassBindingReference classReference = context.getClassReference();
      consequences.addTarget(
          KeepTarget.builder()
              .setItemReference(bindingsHelper.defineFreshMemberBinding(context))
              .build());
      consequences.addTarget(KeepTarget.builder().setItemReference(classReference).build());
    }

    @Override
    public void visitEnd() {
      parent.accept(
          builder
              .setMetaInfo(metaInfoBuilder.build())
              .setBindings(bindingsHelper.build())
              .setConsequences(consequences.build())
              .build());

      super.visitEnd();
    }
  }

  private static class KeepBindingsVisitor extends AnnotationVisitorBase {
    private final ParsingContext parsingContext;
    private final UserBindingsHelper helper;

    public KeepBindingsVisitor(
        PropertyParsingContext parsingContext,
        UserBindingsHelper helper,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.helper = helper;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (AnnotationConstants.Binding.isDescriptor(descriptor)) {
        return new KeepBindingVisitor(
            parsingContext.annotation(descriptor), helper, annotationVisitor);
      }
      return annotationVisitor;
    }
  }

  private static class KeepPreconditionsVisitor extends AnnotationVisitorBase {
    private final ParsingContext parsingContext;
    private final Parent<KeepPreconditions> parent;
    private final KeepPreconditions.Builder builder = KeepPreconditions.builder();
    private final UserBindingsHelper bindingsHelper;

    public KeepPreconditionsVisitor(
        PropertyParsingContext parsingContext,
        Parent<KeepPreconditions> parent,
        UserBindingsHelper bindingsHelper,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.bindingsHelper = bindingsHelper;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (Condition.isDescriptor(descriptor)) {
        return new KeepConditionVisitor(
            parsingContext.annotation(descriptor),
            builder::addCondition,
            bindingsHelper,
            annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      parent.accept(builder.build());
      super.visitEnd();
    }
  }

  private static class KeepConsequencesVisitor extends AnnotationVisitorBase {
    private final ParsingContext parsingContext;
    private final Parent<KeepConsequences> parent;
    private final KeepConsequences.Builder builder = KeepConsequences.builder();
    private final UserBindingsHelper bindingsHelper;

    public KeepConsequencesVisitor(
        PropertyParsingContext parsingContext,
        Parent<KeepConsequences> parent,
        UserBindingsHelper bindingsHelper,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.bindingsHelper = bindingsHelper;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      assert name == null;
      if (Target.isDescriptor(descriptor)) {
        return KeepTargetVisitor.create(
            parsingContext.annotation(descriptor),
            builder::addTarget,
            bindingsHelper,
            annotationVisitor);
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      parent.accept(builder.build());
      super.visitEnd();
    }
  }

  /** Parsing of @CheckRemoved and @CheckOptimizedOut on a class context. */
  private static class CheckRemovedClassVisitor extends AnnotationVisitorBase {

    private final ParsingContext parsingContext;
    private final Parent<KeepCheck> parent;
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final String className;
    private final KeepCheckKind kind;

    public CheckRemovedClassVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepCheck> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        String className,
        KeepCheckKind kind,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.parent = parent;
      this.className = className;
      this.kind = kind;
      addContext.accept(metaInfoBuilder);
    }

    @Override
    public void visit(String name, Object value) {
      if (name.equals(Edge.description) && value instanceof String) {
        metaInfoBuilder.setDescription((String) value);
      }
      super.visit(name, value);
    }

    @Override
    public void visitEnd() {
      UserBindingsHelper bindingsHelper = new UserBindingsHelper();
      KeepItemVisitorBase itemVisitor =
          new KeepItemVisitorBase(parsingContext, null) {
            @Override
            public UserBindingsHelper getBindingsHelper() {
              return bindingsHelper;
            }
          };
      itemVisitor.visit(Item.className, className);
      itemVisitor.visitEnd();
      parent.accept(
          KeepCheck.builder()
              .setMetaInfo(metaInfoBuilder.build())
              .setKind(kind)
              .setBindings(itemVisitor.getBindingsHelper().build())
              .setItemReference(itemVisitor.getItemReference())
              .build());
      super.visitEnd();
    }
  }

  /** Parsing of @CheckRemoved and @CheckOptimizedOut on a class context. */
  private static class CheckRemovedMemberVisitor extends AnnotationVisitorBase {

    private final Parent<KeepDeclaration> parent;
    private final KeepMemberBindingReference context;
    private final KeepEdgeMetaInfo.Builder metaInfoBuilder = KeepEdgeMetaInfo.builder();
    private final KeepCheckKind kind;
    private final UserBindingsHelper bindingsHelper = new UserBindingsHelper();

    CheckRemovedMemberVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepDeclaration> parent,
        Consumer<KeepEdgeMetaInfo.Builder> addContext,
        Function<UserBindingsHelper, KeepMemberItemPattern> contextBuilder,
        KeepCheckKind kind,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      this.context = bindingsHelper.defineFreshMemberBinding(contextBuilder.apply(bindingsHelper));
      this.kind = kind;
      addContext.accept(metaInfoBuilder);
    }

    @Override
    public void visit(String name, Object value) {
      if (name.equals(Edge.description) && value instanceof String) {
        metaInfoBuilder.setDescription((String) value);
      }
      super.visit(name, value);
    }

    @Override
    public void visitEnd() {
      parent.accept(buildKeepCheckFromItem(metaInfoBuilder.build(), kind, context, bindingsHelper));
      super.visitEnd();
    }

    private static KeepCheck buildKeepCheckFromItem(
        KeepEdgeMetaInfo metaInfo,
        KeepCheckKind kind,
        KeepBindingReference itemReference,
        UserBindingsHelper bindingsHelper) {
      return KeepCheck.builder()
          .setMetaInfo(metaInfo)
          .setKind(kind)
          .setBindings(bindingsHelper.build())
          .setItemReference(itemReference)
          .build();
    }
  }

  private static class ClassDeclarationParser extends DeclarationParser<KeepClassBindingReference> {

    private final ParsingContext parsingContext;
    private final Supplier<UserBindingsHelper> getBindingsHelper;

    private KeepClassBindingReference boundClassReference = null;
    private final ClassNameParser classNameParser;
    private final ClassNameParser annotatedByParser;
    private final InstanceOfParser instanceOfParser;
    private final List<Parser<?>> parsers;

    public ClassDeclarationParser(
        ParsingContext parsingContext, Supplier<UserBindingsHelper> getBindingsHelper) {
      this.parsingContext = parsingContext.group(Item.classGroup);
      this.getBindingsHelper = getBindingsHelper;
      classNameParser = new ClassNameParser(parsingContext.group(Item.classNameGroup));
      classNameParser.setProperty(Item.className, ClassNameProperty.NAME);
      classNameParser.setProperty(Item.classConstant, ClassNameProperty.CONSTANT);
      classNameParser.setProperty(Item.classNamePattern, ClassNameProperty.PATTERN);

      annotatedByParser = new ClassNameParser(parsingContext.group(Item.classAnnotatedByGroup));
      annotatedByParser.setProperty(Item.classAnnotatedByClassName, ClassNameProperty.NAME);
      annotatedByParser.setProperty(Item.classAnnotatedByClassConstant, ClassNameProperty.CONSTANT);
      annotatedByParser.setProperty(
          Item.classAnnotatedByClassNamePattern, ClassNameProperty.PATTERN);

      instanceOfParser = new InstanceOfParser(parsingContext);
      instanceOfParser.setProperty(Item.instanceOfPattern, InstanceOfProperties.PATTERN);
      instanceOfParser.setProperty(Item.instanceOfClassName, InstanceOfProperties.NAME);
      instanceOfParser.setProperty(Item.instanceOfClassConstant, InstanceOfProperties.CONSTANT);
      instanceOfParser.setProperty(
          Item.instanceOfClassNameExclusive, InstanceOfProperties.NAME_EXCL);
      instanceOfParser.setProperty(
          Item.instanceOfClassConstantExclusive, InstanceOfProperties.CONSTANT_EXCL);

      parsers = ImmutableList.of(classNameParser, annotatedByParser, instanceOfParser);
    }

    @Override
    public List<Parser<?>> parsers() {
      return parsers;
    }

    private boolean isBindingReferenceDefined() {
      return boundClassReference != null;
    }

    private boolean classPatternsAreDeclared() {
      return classNameParser.isDeclared()
          || annotatedByParser.isDeclared()
          || instanceOfParser.isDeclared();
    }

    private void checkAllowedDefinitions() {
      if (isBindingReferenceDefined() && classPatternsAreDeclared()) {
        throw parsingContext.error(
            "Cannot reference a class binding and class patterns for a single class item");
      }
    }

    @Override
    public boolean isDeclared() {
      return isBindingReferenceDefined() || super.isDeclared();
    }

    public KeepClassBindingReference getValue() {
      checkAllowedDefinitions();
      if (isBindingReferenceDefined()) {
        return boundClassReference;
      }
      KeepClassItemPattern classItemPattern;
      if (classPatternsAreDeclared()) {
        classItemPattern =
            KeepClassItemPattern.builder()
                .setClassNamePattern(
                    classNameParser.getValueOrDefault(KeepQualifiedClassNamePattern.any()))
                .setAnnotatedByPattern(OptionalPattern.ofNullable(annotatedByParser.getValue()))
                .setInstanceOfPattern(
                    instanceOfParser.getValueOrDefault(KeepInstanceOfPattern.any()))
                .build();
      } else {
        assert isDefault();
        classItemPattern = KeepClassItemPattern.any();
      }
      return getBindingsHelper.get().defineFreshClassBinding(classItemPattern);
    }

    public void setBindingReference(KeepClassBindingReference bindingReference) {
      if (isBindingReferenceDefined()) {
        throw parsingContext.error(
            "Cannot reference multiple class bindings for a single class item");
      }
      this.boundClassReference = bindingReference;
    }

    @Override
    public boolean tryParse(String name, Object value) {
      if (name.equals(Item.classFromBinding) && value instanceof String) {
        KeepBindingSymbol symbol = getBindingsHelper.get().resolveUserBinding((String) value);
        setBindingReference(KeepBindingReference.forClass(symbol));
        return true;
      }
      return super.tryParse(name, value);
    }
  }

  private static class MethodDeclarationParser extends DeclarationParser<KeepMethodPattern> {

    private final ParsingContext parsingContext;
    private KeepMethodAccessPattern.Builder accessBuilder = null;
    private KeepMethodPattern.Builder builder = null;
    private final ClassNameParser annotatedByParser;
    private final StringPatternParser nameParser;
    private final MethodReturnTypeParser returnTypeParser;
    private final MethodParametersParser parametersParser;

    private final List<Parser<?>> parsers;

    private MethodDeclarationParser(ParsingContext parsingContext) {
      this.parsingContext = parsingContext;

      annotatedByParser = new ClassNameParser(parsingContext.group(Item.methodAnnotatedByGroup));
      annotatedByParser.setProperty(Item.methodAnnotatedByClassName, ClassNameProperty.NAME);
      annotatedByParser.setProperty(
          Item.methodAnnotatedByClassConstant, ClassNameProperty.CONSTANT);
      annotatedByParser.setProperty(
          Item.methodAnnotatedByClassNamePattern, ClassNameProperty.PATTERN);

      nameParser = new StringPatternParser(parsingContext.group(Item.methodNameGroup));
      nameParser.setProperty(Item.methodName, StringProperty.EXACT);
      nameParser.setProperty(Item.methodNamePattern, StringProperty.PATTERN);

      returnTypeParser = new MethodReturnTypeParser(parsingContext.group(Item.returnTypeGroup));
      returnTypeParser.setProperty(Item.methodReturnType, TypeProperty.TYPE_NAME);
      returnTypeParser.setProperty(Item.methodReturnTypeConstant, TypeProperty.TYPE_CONSTANT);
      returnTypeParser.setProperty(Item.methodReturnTypePattern, TypeProperty.TYPE_PATTERN);

      parametersParser = new MethodParametersParser(parsingContext.group(Item.parametersGroup));
      parametersParser.setProperty(Item.methodParameters, TypeProperty.TYPE_NAME);
      parametersParser.setProperty(Item.methodParameterTypePatterns, TypeProperty.TYPE_PATTERN);

      parsers = ImmutableList.of(annotatedByParser, nameParser, returnTypeParser, parametersParser);
    }

    @Override
    List<Parser<?>> parsers() {
      return parsers;
    }

    private KeepMethodPattern.Builder getBuilder() {
      if (builder == null) {
        builder = KeepMethodPattern.builder();
      }
      return builder;
    }

    @Override
    public boolean isDeclared() {
      return accessBuilder != null || builder != null || super.isDeclared();
    }

    public KeepMethodPattern getValue() {
      if (accessBuilder != null) {
        getBuilder().setAccessPattern(accessBuilder.build());
      }
      if (annotatedByParser.isDeclared()) {
        getBuilder().setAnnotatedByPattern(OptionalPattern.of(annotatedByParser.getValue()));
      }
      if (nameParser.isDeclared()) {
        KeepStringPattern namePattern = nameParser.getValue();
        getBuilder().setNamePattern(KeepMethodNamePattern.fromStringPattern(namePattern));
      }
      if (returnTypeParser.isDeclared()) {
        getBuilder().setReturnTypePattern(returnTypeParser.getValue());
      }
      if (parametersParser.isDeclared()) {
        getBuilder().setParametersPattern(parametersParser.getValue());
      }
      return builder != null ? builder.build() : null;
    }

    @Override
    public AnnotationVisitor tryParseArray(String name, AnnotationVisitor annotationVisitor) {
      if (name.equals(Item.methodAccess)) {
        accessBuilder = KeepMethodAccessPattern.builder();
        return new MethodAccessVisitor(parsingContext, accessBuilder, annotationVisitor);
      }
      return super.tryParseArray(name, annotationVisitor);
    }
  }

  private static class FieldDeclarationParser extends DeclarationParser<KeepFieldPattern> {

    private final ParsingContext parsingContext;
    private final ClassNameParser annotatedByParser;
    private final StringPatternParser nameParser;
    private final FieldTypeParser typeParser;
    private KeepFieldAccessPattern.Builder accessBuilder = null;
    private KeepFieldPattern.Builder builder = null;
    private final List<Parser<?>> parsers;

    public FieldDeclarationParser(ParsingContext parsingContext) {
      this.parsingContext = parsingContext;
      annotatedByParser = new ClassNameParser(parsingContext.group(Item.fieldAnnotatedByGroup));
      annotatedByParser.setProperty(Item.fieldAnnotatedByClassName, ClassNameProperty.NAME);
      annotatedByParser.setProperty(Item.fieldAnnotatedByClassConstant, ClassNameProperty.CONSTANT);
      annotatedByParser.setProperty(
          Item.fieldAnnotatedByClassNamePattern, ClassNameProperty.PATTERN);

      nameParser = new StringPatternParser(parsingContext.group(Item.fieldNameGroup));
      nameParser.setProperty(Item.fieldName, StringProperty.EXACT);
      nameParser.setProperty(Item.fieldNamePattern, StringProperty.PATTERN);

      typeParser = new FieldTypeParser(parsingContext.group(Item.fieldTypeGroup));
      typeParser.setProperty(Item.fieldTypePattern, TypeProperty.TYPE_PATTERN);
      typeParser.setProperty(Item.fieldType, TypeProperty.TYPE_NAME);
      typeParser.setProperty(Item.fieldTypeConstant, TypeProperty.TYPE_CONSTANT);

      parsers = ImmutableList.of(annotatedByParser, nameParser, typeParser);
    }

    @Override
    public List<Parser<?>> parsers() {
      return parsers;
    }

    private KeepFieldPattern.Builder getBuilder() {
      if (builder == null) {
        builder = KeepFieldPattern.builder();
      }
      return builder;
    }

    @Override
    public boolean isDeclared() {
      return accessBuilder != null || builder != null || super.isDeclared();
    }

    public KeepFieldPattern getValue() {
      if (accessBuilder != null) {
        getBuilder().setAccessPattern(accessBuilder.build());
      }
      if (annotatedByParser.isDeclared()) {
        getBuilder().setAnnotatedByPattern(OptionalPattern.of(annotatedByParser.getValue()));
      }
      if (nameParser.isDeclared()) {
        getBuilder().setNamePattern(KeepFieldNamePattern.fromStringPattern(nameParser.getValue()));
      }
      if (typeParser.isDeclared()) {
        getBuilder().setTypePattern(typeParser.getValue());
      }
      return builder != null ? builder.build() : null;
    }

    @Override
    public AnnotationVisitor tryParseArray(String name, AnnotationVisitor annotationVisitor) {
      if (name.equals(Item.fieldAccess)) {
        accessBuilder = KeepFieldAccessPattern.builder();
        return new FieldAccessVisitor(parsingContext, accessBuilder, annotationVisitor);
      }
      return super.tryParseArray(name, annotationVisitor);
    }
  }

  private static class MemberDeclarationParser extends DeclarationParser<KeepMemberPattern> {

    private final ParsingContext parsingContext;
    private KeepMemberAccessPattern.Builder accessBuilder = null;
    private final ClassNameParser annotatedByParser;

    private final MethodDeclarationParser methodDeclaration;
    private final FieldDeclarationParser fieldDeclaration;
    private final List<Parser<?>> parsers;

    MemberDeclarationParser(ParsingContext parsingContext) {
      this.parsingContext = parsingContext.group(Item.memberGroup);

      annotatedByParser = new ClassNameParser(parsingContext.group(Item.memberAnnotatedByGroup));
      annotatedByParser.setProperty(Item.memberAnnotatedByClassName, ClassNameProperty.NAME);
      annotatedByParser.setProperty(
          Item.memberAnnotatedByClassConstant, ClassNameProperty.CONSTANT);
      annotatedByParser.setProperty(
          Item.memberAnnotatedByClassNamePattern, ClassNameProperty.PATTERN);

      methodDeclaration = new MethodDeclarationParser(parsingContext);
      fieldDeclaration = new FieldDeclarationParser(parsingContext);
      parsers = ImmutableList.of(annotatedByParser, methodDeclaration, fieldDeclaration);
    }

    @Override
    public List<Parser<?>> parsers() {
      return parsers;
    }

    @Override
    public boolean isDeclared() {
      return accessBuilder != null || super.isDeclared();
    }

    public KeepMemberPattern getValue() {
      KeepMethodPattern method = methodDeclaration.getValue();
      KeepFieldPattern field = fieldDeclaration.getValue();
      if (accessBuilder != null || annotatedByParser.isDeclared()) {
        if (method != null || field != null) {
          throw parsingContext.error(
              "Cannot define common member access as well as field or method pattern");
        }
        return KeepMemberPattern.memberBuilder()
            .applyIf(accessBuilder != null, b -> b.setAccessPattern(accessBuilder.build()))
            .setAnnotatedByPattern(OptionalPattern.ofNullable(annotatedByParser.getValue()))
            .build();
      }
      if (method != null && field != null) {
        throw parsingContext.error("Cannot define both a field and a method pattern");
      }
      if (method != null) {
        return method;
      }
      if (field != null) {
        return field;
      }
      return null;
    }

    @Override
    public AnnotationVisitor tryParseArray(String name, AnnotationVisitor annotationVisitor) {
      if (name.equals(Item.memberAccess)) {
        accessBuilder = KeepMemberAccessPattern.memberBuilder();
        return new MemberAccessVisitor(parsingContext, accessBuilder, annotationVisitor);
      }
      return super.tryParseArray(name, annotationVisitor);
    }
  }

  private abstract static class KeepItemVisitorBase extends AnnotationVisitorBase {
    private final ParsingContext parsingContext;
    private String memberBindingReference = null;
    private ItemKind kind = null;
    protected final ClassDeclarationParser classDeclaration;
    private final MemberDeclarationParser memberDeclaration;

    public abstract UserBindingsHelper getBindingsHelper();

    public boolean useBindingForClassAndMembers() {
      return true;
    }

    // Constructed bindings available once visitEnd has been called.
    private List<KeepBindingReference> itemReferences = null;

    KeepItemVisitorBase(ParsingContext parsingContext, AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      classDeclaration = new ClassDeclarationParser(parsingContext, this::getBindingsHelper);
      memberDeclaration = new MemberDeclarationParser(parsingContext);
    }

    public Collection<KeepBindingReference> getItems() {
      if (itemReferences == null || kind == null) {
        throw parsingContext.error("Items not finalized. Missing call to visitEnd()");
      }
      return itemReferences;
    }

    public KeepBindingReference getItemReference() {
      if (itemReferences == null) {
        throw parsingContext.error("Item reference not finalized. Missing call to visitEnd()");
      }
      if (itemReferences.size() > 1) {
        throw parsingContext.error("Ambiguous item reference.");
      }
      return itemReferences.get(0);
    }

    public ItemKind getKind() {
      return kind;
    }

    void setKind(ItemKind kind) {
      assert kind != null;
      this.kind = kind;
    }

    public boolean isDefaultMemberDeclaration() {
      return memberDeclaration.isDefault();
    }

    @Override
    public void visitEnum(String name, String descriptor, String value) {
      super.visitEnum(name, descriptor, value);
      if (!AnnotationConstants.Kind.isDescriptor(descriptor)) {
        return;
      }
      ItemKind kind = ItemKind.fromString(value);
      if (kind != null) {
        setKind(kind);
      }
    }

    @Override
    public void visit(String name, Object value) {
      super.visit(name, value);
      if (name.equals(Item.memberFromBinding) && value instanceof String) {
        memberBindingReference = (String) value;
        return;
      }
      if (classDeclaration.tryParse(name, value) || memberDeclaration.tryParse(name, value)) {
        return;
      }
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
      AnnotationVisitor annotationVisitor = super.visitAnnotation(name, descriptor);
      AnnotationVisitor visitor =
          classDeclaration.tryParseAnnotation(name, descriptor, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      visitor = memberDeclaration.tryParseAnnotation(name, descriptor, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      return annotationVisitor;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      AnnotationVisitor visitor = memberDeclaration.tryParseArray(name, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      return annotationVisitor;
    }

    private void visitEndWithMemberBindingReference() {
      if (classDeclaration.isDeclared() || memberDeclaration.isDeclared()) {
        throw parsingContext.error(
            "Cannot define an item explicitly and via a member-binding reference");
      }
      KeepBindingSymbol symbol = getBindingsHelper().resolveUserBinding(memberBindingReference);
      KeepMemberBindingReference memberBinding = KeepBindingReference.forMember(symbol);

      // If no explicit kind is set, the member binding implies it is just members.
      if (kind == null) {
        kind = ItemKind.ONLY_MEMBERS;
      }

      if (!kind.includesClass()) {
        itemReferences = Collections.singletonList(memberBinding);
        return;
      }

      KeepClassBindingReference holderReference =
          getBindingsHelper().getItem(memberBinding).asMemberItemPattern().getClassReference();
      itemReferences =
          ImmutableList.of(ensureCorrectBindingForMemberHolder(holderReference), memberBinding);
    }

    private KeepClassBindingReference ensureCorrectBindingForMemberHolder(
        KeepClassBindingReference bindingReference) {
      return useBindingForClassAndMembers()
          ? bindingReference
          : getBindingsHelper()
              .defineFreshClassBinding(getBindingsHelper().getClassItem(bindingReference));
    }

    @Override
    public void visitEnd() {
      super.visitEnd();

      // Item defined by binding reference.
      if (memberBindingReference != null) {
        visitEndWithMemberBindingReference();
        return;
      }

      // If no explicit kind is set, extract it based on the member pattern.
      KeepMemberPattern memberPattern = memberDeclaration.getValue();
      if (kind == null) {
        if (memberPattern == null) {
          kind = ItemKind.ONLY_CLASS;
        } else if (memberPattern.isMethod()) {
          kind = ItemKind.ONLY_METHODS;
        } else if (memberPattern.isField()) {
          kind = ItemKind.ONLY_FIELDS;
        } else if (memberPattern.isGeneralMember()) {
          kind = ItemKind.ONLY_MEMBERS;
        } else {
          assert false;
        }
      }

      // If the pattern is only for a class set it and exit.
      if (kind.isOnlyClass()) {
        if (memberDeclaration.isDeclared()) {
          throw parsingContext.error("Item pattern for members is incompatible with kind " + kind);
        }
        itemReferences = Collections.singletonList(classDeclaration.getValue());
        return;
      }

      // At this point the pattern must include members.
      // If no explicit member pattern is defined the implicit pattern is all members.
      // Then refine the member pattern to be as precise as the specified kind.
      assert kind.requiresMembers();
      if (memberPattern == null) {
        memberPattern = KeepMemberPattern.allMembers();
      }

      if (kind.requiresMethods() && !memberPattern.isMethod()) {
        if (memberPattern.isGeneralMember()) {
          memberPattern = KeepMethodPattern.builder().copyFromMemberPattern(memberPattern).build();
        } else {
          assert memberPattern.isField();
          throw parsingContext.error("Item pattern for fields is incompatible with kind " + kind);
        }
      }

      if (kind.requiresFields() && !memberPattern.isField()) {
        if (memberPattern.isGeneralMember()) {
          memberPattern = KeepFieldPattern.builder().copyFromMemberPattern(memberPattern).build();
        } else {
          assert memberPattern.isMethod();
          throw parsingContext.error("Item pattern for methods is incompatible with kind " + kind);
        }
      }

      ImmutableList.Builder<KeepBindingReference> builder = ImmutableList.builder();
      KeepClassBindingReference classReference = classDeclaration.getValue();
      builder.add(
          getBindingsHelper()
              .defineFreshMemberBinding(
                  KeepMemberItemPattern.builder()
                      .setClassReference(classReference)
                      .setMemberPattern(memberPattern)
                      .build()));
      if (kind.includesClass()) {
        builder.add(ensureCorrectBindingForMemberHolder(classReference));
      }
      itemReferences = builder.build();
    }
  }

  private static class KeepBindingVisitor extends KeepItemVisitorBase {

    private final ParsingContext parsingContext;
    private final UserBindingsHelper helper;
    private String bindingName;

    public KeepBindingVisitor(
        AnnotationParsingContext parsingContext,
        UserBindingsHelper helper,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parsingContext = parsingContext;
      this.helper = helper;
    }

    @Override
    public UserBindingsHelper getBindingsHelper() {
      return helper;
    }

    @Override
    public void visit(String name, Object value) {
      if (name.equals(Binding.bindingName) && value instanceof String) {
        bindingName = (String) value;
      }
      super.visit(name, value);
    }

    @Override
    public void visitEnd() {
      super.visitEnd();
      KeepBindingReference bindingReference = getItemReference();
      helper.replaceWithUserBinding(bindingName, bindingReference, parsingContext);
    }
  }

  private static class KeepTargetVisitor extends KeepItemVisitorBase {

    private final Parent<KeepTarget> parent;
    private final UserBindingsHelper bindingsHelper;
    private final ConstraintDeclarationParser constraintsParser;
    private final KeepTarget.Builder builder = KeepTarget.builder();

    static KeepTargetVisitor create(
        AnnotationParsingContext parsingContext,
        Parent<KeepTarget> parent,
        UserBindingsHelper bindingsHelper,
        AnnotationVisitor annotationVisitor) {
      return new KeepTargetVisitor(parsingContext, parent, bindingsHelper, annotationVisitor);
    }

    private KeepTargetVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepTarget> parent,
        UserBindingsHelper bindingsHelper,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      this.bindingsHelper = bindingsHelper;
      constraintsParser = new ConstraintDeclarationParser(parsingContext);
    }

    @Override
    public UserBindingsHelper getBindingsHelper() {
      return bindingsHelper;
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      AnnotationVisitor annotationVisitor = super.visitArray(name);
      AnnotationVisitor visitor =
          constraintsParser.tryParseArray(name, unused -> {}, annotationVisitor);
      if (visitor != null) {
        return visitor;
      }
      return annotationVisitor;
    }

    @Override
    public void visitEnd() {
      super.visitEnd();
      builder.setConstraints(
          constraintsParser.getValueOrDefault(KeepConstraints.defaultConstraints()));
      for (KeepBindingReference item : getItems()) {
        parent.accept(builder.setItemReference(item).build());
      }
    }
  }

  private static class KeepConditionVisitor extends KeepItemVisitorBase {

    private final Parent<KeepCondition> parent;
    private final UserBindingsHelper bindingsHelper;

    public KeepConditionVisitor(
        AnnotationParsingContext parsingContext,
        Parent<KeepCondition> parent,
        UserBindingsHelper bindingsHelper,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.parent = parent;
      this.bindingsHelper = bindingsHelper;
    }

    @Override
    public UserBindingsHelper getBindingsHelper() {
      return bindingsHelper;
    }

    @Override
    public void visitEnd() {
      super.visitEnd();
      parent.accept(KeepCondition.builder().setItemReference(getItemReference()).build());
    }
  }

  private static class MemberAccessVisitor extends AnnotationVisitorBase {
    private KeepMemberAccessPattern.BuilderBase<?, ?> builder;

    public MemberAccessVisitor(
        ParsingContext parsingContext,
        BuilderBase<?, ?> builder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, annotationVisitor);
      this.builder = builder;
    }

    static boolean withNormalizedAccessFlag(String flag, BiPredicate<String, Boolean> fn) {
      boolean allow = !flag.startsWith(MemberAccess.NEGATION_PREFIX);
      return allow
          ? fn.test(flag, true)
          : fn.test(flag.substring(MemberAccess.NEGATION_PREFIX.length()), false);
    }

    @Override
    public void visitEnum(String name, String descriptor, String value) {
      if (AnnotationConstants.MemberAccess.isDescriptor(descriptor)) {
        boolean handled = handleCommonAccessFlags(value);
        if (!handled) {
          unhandledEnum(name, descriptor, value);
        }
      }
      super.visitEnum(name, descriptor, value);
    }

    public boolean handleCommonAccessFlags(String value) {
      return withNormalizedAccessFlag(
          value,
          (flag, allow) -> {
            AccessVisibility visibility = getAccessVisibilityFromString(flag);
            if (visibility != null) {
              builder.setAccessVisibility(visibility, allow);
              return true;
            }
            switch (flag) {
              case MemberAccess.STATIC:
                builder.setStatic(allow);
                return true;
              case MemberAccess.FINAL:
                builder.setFinal(allow);
                return true;
              case MemberAccess.SYNTHETIC:
                builder.setSynthetic(allow);
                return true;
              default:
                return false;
            }
          });
    }

    private AccessVisibility getAccessVisibilityFromString(String value) {
      switch (value) {
        case MemberAccess.PUBLIC:
          return AccessVisibility.PUBLIC;
        case MemberAccess.PROTECTED:
          return AccessVisibility.PROTECTED;
        case MemberAccess.PACKAGE_PRIVATE:
          return AccessVisibility.PACKAGE_PRIVATE;
        case MemberAccess.PRIVATE:
          return AccessVisibility.PRIVATE;
        default:
          return null;
      }
    }
  }

  private static class MethodAccessVisitor extends MemberAccessVisitor {

    private KeepMethodAccessPattern.Builder methodAccessBuilder;

    public MethodAccessVisitor(
        ParsingContext parsingContext,
        KeepMethodAccessPattern.Builder builder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, builder, annotationVisitor);
      this.methodAccessBuilder = builder;
    }

    @Override
    public void visitEnum(String name, String descriptor, String value) {
      if (AnnotationConstants.MethodAccess.isDescriptor(descriptor)) {
        boolean handled =
            withNormalizedAccessFlag(
                value,
                (flag, allow) -> {
                  switch (flag) {
                    case MethodAccess.SYNCHRONIZED:
                      methodAccessBuilder.setSynchronized(allow);
                      return true;
                    case MethodAccess.BRIDGE:
                      methodAccessBuilder.setBridge(allow);
                      return true;
                    case MethodAccess.NATIVE:
                      methodAccessBuilder.setNative(allow);
                      return true;
                    case MethodAccess.ABSTRACT:
                      methodAccessBuilder.setAbstract(allow);
                      return true;
                    case MethodAccess.STRICT_FP:
                      methodAccessBuilder.setStrictFp(allow);
                      return true;
                    default:
                      return false;
                  }
                });
        if (!handled) {
          handled = handleCommonAccessFlags(value);
          if (!handled) {
            unhandledEnum(name, descriptor, value);
          }
        }
      }
      super.visitEnum(name, descriptor, value);
    }
  }

  private static class FieldAccessVisitor extends MemberAccessVisitor {

    private KeepFieldAccessPattern.Builder fieldAccessBuilder;

    public FieldAccessVisitor(
        ParsingContext parsingContext,
        KeepFieldAccessPattern.Builder builder,
        AnnotationVisitor annotationVisitor) {
      super(parsingContext, builder, annotationVisitor);
      this.fieldAccessBuilder = builder;
    }

    @Override
    public void visitEnum(String name, String descriptor, String value) {
      if (AnnotationConstants.FieldAccess.isDescriptor(descriptor)) {
        boolean handled =
            withNormalizedAccessFlag(
                value,
                (flag, allow) -> {
                  switch (flag) {
                    case FieldAccess.VOLATILE:
                      fieldAccessBuilder.setVolatile(allow);
                      return true;
                    case FieldAccess.TRANSIENT:
                      fieldAccessBuilder.setTransient(allow);
                      return true;
                    default:
                      return false;
                  }
                });
        if (!handled) {
          handled = handleCommonAccessFlags(value);
          if (!handled) {
            unhandledEnum(name, descriptor, value);
          }
        }
      }
      super.visitEnum(name, descriptor, value);
    }
  }
}
