// Copyright (c) 2019, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.analysis.proto;

import static com.android.tools.r8.ir.analysis.proto.ProtoUtils.getInfoValueFromMessageInfoConstructionInvoke;
import static com.android.tools.r8.ir.analysis.proto.ProtoUtils.getObjectsArrayValuesFromMessageInfoConstructionInvoke;

import com.android.tools.r8.errors.CompilationError;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexItemFactory;
import com.android.tools.r8.graph.DexMethod;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexReference;
import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.graph.ProgramField;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.ir.analysis.proto.schema.DeadProtoFieldObject;
import com.android.tools.r8.ir.analysis.proto.schema.LiveProtoFieldObject;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoBoxedBooleanObject;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoBoxedPrimitiveObject;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoConstNumberObject;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoFieldInfo;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoFieldType;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoFieldTypeFactory;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoMapEntryLiteObject;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoMessageInfo;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoMessageInfo.ProtoMessageInfoBuilderException;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoObject;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoObjectFromInvokeStatic;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoObjectFromInvokeVirtual;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoObjectFromStaticGet;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoStringObject;
import com.android.tools.r8.ir.analysis.proto.schema.ProtoTypeObject;
import com.android.tools.r8.ir.analysis.type.PrimitiveTypeElement;
import com.android.tools.r8.ir.code.ConstClass;
import com.android.tools.r8.ir.code.ConstString;
import com.android.tools.r8.ir.code.DexItemBasedConstString;
import com.android.tools.r8.ir.code.Instruction;
import com.android.tools.r8.ir.code.InvokeMethod;
import com.android.tools.r8.ir.code.InvokeStatic;
import com.android.tools.r8.ir.code.InvokeVirtual;
import com.android.tools.r8.ir.code.StaticGet;
import com.android.tools.r8.ir.code.Value;
import com.android.tools.r8.naming.dexitembasedstring.NameComputationInfo;
import com.android.tools.r8.utils.ValueUtils.ArrayValues;
import com.android.tools.r8.utils.internal.Box;
import com.android.tools.r8.utils.internal.ThrowingCharIterator;
import com.android.tools.r8.utils.internal.ThrowingIntIterator;
import com.android.tools.r8.utils.internal.ThrowingIterator;
import com.android.tools.r8.utils.internal.TraversalContinuation;
import java.io.UTFDataFormatException;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.OptionalInt;

/**
 * The generated class for a protobuf message will have a dynamicMethod(), where the schema of the
 * protobuf message is encoded:
 *
 * <pre>
 *   class SomeMessage {
 *     ...
 *     Object dynamicMethod(MethodToInvoke method) {
 *       switch (method) {
 *         ...
 *         case BUILD_MESSAGE_INFO:
 *           Object[] objects = new Object[] { ... };
 *           String info = "...";
 *           return newMessageInfo(DEFAULT_INSTANCE, info, objects);
 *         ...
 *       }
 *     }
 *   }
 * </pre>
 *
 * This class can be used to decode the encoded schema, given the values `objects` and `info`.
 */
public class RawMessageInfoDecoder {

  private final ProtoFieldTypeFactory factory;
  private final ProtoReferences references;

  RawMessageInfoDecoder(ProtoFieldTypeFactory factory, ProtoReferences references) {
    this.factory = factory;
    this.references = references;
  }

  public ProtoMessageInfo run(ProgramMethod dynamicMethod, InvokeMethod invoke) {
    assert references.isMessageInfoConstruction(invoke);
    Value infoValue = getInfoValueFromMessageInfoConstructionInvoke(invoke, references);
    ArrayValues objectsValues =
        getObjectsArrayValuesFromMessageInfoConstructionInvoke(invoke, references);
    return run(dynamicMethod, infoValue, objectsValues);
  }

  public ProtoMessageInfo run(
      ProgramMethod dynamicMethod, Value infoValue, ArrayValues objectsValues) {
    try {
      ProtoMessageInfo.Builder builder = ProtoMessageInfo.builder(dynamicMethod);
      ThrowingIntIterator<InvalidRawMessageInfoException> infoIterator =
          createInfoIterator(infoValue);

      // flags := info[0].
      int flags = infoIterator.nextIntComputeIfAbsent(this::invalidInfoFailure);
      builder.setFlags(flags);

      // fieldCount := info[1].
      int fieldCount = infoIterator.nextIntComputeIfAbsent(this::invalidInfoFailure);
      if (fieldCount == 0) {
        return builder.build();
      }

      // numberOfOneOfObjects := info[2].
      int numberOfOneOfObjects = infoIterator.nextIntComputeIfAbsent(this::invalidInfoFailure);

      // numberOfHasBitsObjects := info[3].
      int numberOfHasBitsObjects = infoIterator.nextIntComputeIfAbsent(this::invalidInfoFailure);

      // minFieldNumber     := info[4].
      // maxFieldNumber     := info[5].
      // entryCount         := info[6].
      // mapFieldCount      := info[7].
      // repeatedFieldCount := info[8].
      // checkInitialized   := info[9].
      for (int i = 4; i < 10; i++) {
        // No need to store these values, since they can be computed from the rest (and need to be
        // recomputed if the proto is changed).
        infoIterator.nextIntComputeIfAbsent(this::invalidInfoFailure);
      }

      if (objectsValues == null) {
        throw new InvalidRawMessageInfoException();
      }
      ThrowingIterator<Value, InvalidRawMessageInfoException> objectIterator =
          ThrowingIterator.fromIterator(objectsValues.getElementValues().iterator());

      for (int i = 0; i < numberOfOneOfObjects; i++) {
        ProtoObject oneOfObject =
            createProtoObject(
                objectIterator.computeNextIfAbsent(this::invalidObjectsFailure), dynamicMethod);
        if (!oneOfObject.isProtoFieldObject()) {
          throw new InvalidRawMessageInfoException();
        }
        ProtoObject oneOfCaseObject =
            createProtoObject(
                objectIterator.computeNextIfAbsent(this::invalidObjectsFailure), dynamicMethod);
        if (!oneOfCaseObject.isProtoFieldObject()) {
          throw new InvalidRawMessageInfoException();
        }
        builder.addOneOfObject(
            oneOfObject.asProtoFieldObject(), oneOfCaseObject.asProtoFieldObject());
      }

      for (int i = 0; i < numberOfHasBitsObjects; i++) {
        ProtoObject hasBitsObject =
            createProtoObject(
                objectIterator.computeNextIfAbsent(this::invalidObjectsFailure), dynamicMethod);
        if (!hasBitsObject.isProtoFieldObject()) {
          throw new InvalidRawMessageInfoException();
        }
        builder.addHasBitsObject(hasBitsObject.asProtoFieldObject());
      }

      boolean isProto2 = ProtoUtils.isProto2(flags);
      for (int i = 0; i < fieldCount; i++) {
        // Extract field-specific portion of "info" string.
        int fieldNumber = infoIterator.nextIntComputeIfAbsent(this::invalidInfoFailure);
        int fieldTypeWithExtraBits = infoIterator.nextIntComputeIfAbsent(this::invalidInfoFailure);
        ProtoFieldType fieldType = factory.createField(fieldTypeWithExtraBits);
        if (fieldType.serialize() != fieldTypeWithExtraBits) {
          throw new CompilationError(
              "Unexpected proto field type `" + fieldTypeWithExtraBits + "`");
        }

        OptionalInt auxData;
        if (fieldType.hasAuxData(isProto2)) {
          auxData = OptionalInt.of(infoIterator.nextIntComputeIfAbsent(this::invalidInfoFailure));
        } else {
          auxData = OptionalInt.empty();
        }

        // Extract field-specific portion of "objects" array.
        int numberOfObjects = fieldType.numberOfObjects(isProto2, factory);
        try {
          List<ProtoObject> objects = new ArrayList<>(numberOfObjects);
          for (Value value : objectIterator.take(numberOfObjects)) {
            objects.add(createProtoObject(value, dynamicMethod));
          }
          builder.addField(new ProtoFieldInfo(fieldNumber, fieldType, auxData, objects));
        } catch (NoSuchElementException e) {
          throw new InvalidRawMessageInfoException();
        }
      }

      // Verify that the input was fully consumed.
      if (infoIterator.hasNext() || objectIterator.hasNext()) {
        throw new InvalidRawMessageInfoException();
      }

      return builder.build();
    } catch (InvalidRawMessageInfoException | ProtoMessageInfoBuilderException e) {
      return null;
    }
  }

  private ProtoObject createProtoObject(Value value, ProgramMethod context)
      throws InvalidRawMessageInfoException {
    Value root = value.getAliasedValue();
    if (!root.isPhi()) {
      Instruction definition = root.definition;
      if (definition.isConstClass()) {
        ConstClass constClass = definition.asConstClass();
        return new ProtoTypeObject(constClass.getType());
      } else if (definition.isConstString()) {
        ConstString constString = definition.asConstString();
        ProgramField field =
            lookupUniqueInstanceFieldWithName(context.getHolder(), constString.getValue());
        if (field != null) {
          return new LiveProtoFieldObject(field);
        }
        // This const-string refers to a field that no longer exists. In this case, we create a
        // special dead-object instead of failing with an InvalidRawMessageInfoException below.
        return new DeadProtoFieldObject(context.getHolderType(), constString.getValue());
      } else if (definition.isDexItemBasedConstString()) {
        DexItemBasedConstString constString = definition.asDexItemBasedConstString();
        DexReference reference = constString.getItem();
        NameComputationInfo<?> nameComputationInfo = constString.getNameComputationInfo();
        if (reference.isDexField() && nameComputationInfo.isFieldNameComputationInfo()) {
          DexField fieldReference = reference.asDexField();
          ProgramField field = context.getHolder().lookupProgramField(fieldReference);
          if (field != null) {
            return new LiveProtoFieldObject(field);
          }
          // This const-string refers to a field that no longer exists. In this case, we create a
          // special dead-object instead of failing with an InvalidRawMessageInfoException below.
          return new DeadProtoFieldObject(context.getHolderType(), fieldReference.getName());
        }
      } else if (definition.isInvokeStatic()) {
        InvokeStatic invoke = definition.asInvokeStatic();
        if (invoke.arguments().isEmpty()) {
          return new ProtoObjectFromInvokeStatic(invoke.getInvokedMethod());
        } else if (invoke
            .getInvokedMethod()
            .isIdenticalTo(references.mapEntryLiteNewDefaultInstance)) {
          if (!isSupportedMapEntryLiteNewDefaultInstanceCreation(invoke)) {
            throw new InvalidRawMessageInfoException();
          }
          // newDefaultInstance has the signature below, and is used to initialize a singleton
          // "default instance" for a specific map entry type.
          //
          // public static <K, V> MapEntryLite<K, V> newDefaultInstance(
          //     WireFormat.FieldType keyType,
          //     K defaultKey,
          //     WireFormat.FieldType valueType,
          //     V defaultValue)
          Instruction keyTypeInstruction = invoke.getArgument(0).getAliasedValue().getDefinition();
          Instruction defaultKeyInstruction =
              invoke.getArgument(1).getAliasedValue().getDefinition();
          Instruction valueTypeInstruction =
              invoke.getArgument(2).getAliasedValue().getDefinition();
          Instruction defaultValueInstruction =
              invoke.getArgument(3).getAliasedValue().getDefinition();

          ProtoObject keyType = decodeMapEntryKeyOrValueType(keyTypeInstruction);
          ProtoObject defaultKey = decodeMapEntryDefaultKey(defaultKeyInstruction);
          ProtoObject valueType = decodeMapEntryKeyOrValueType(valueTypeInstruction);
          ProtoObject defaultValue = decodeMapEntryDefaultValue(defaultValueInstruction);

          return new ProtoMapEntryLiteObject(
              invoke.getInvokedMethod(), keyType, defaultKey, valueType, defaultValue);
        }
      } else if (definition.isStaticGet()) {
        StaticGet staticGet = definition.asStaticGet();
        return new ProtoObjectFromStaticGet(staticGet.getField());
      }
    }
    throw new InvalidRawMessageInfoException();
  }

  public ProgramField lookupUniqueInstanceFieldWithName(
      DexProgramClass clazz, DexString fieldName) {
    Box<ProgramField> result = new Box<>();
    clazz.traverseProgramInstanceFields(
        instanceField -> {
          if (instanceField.getName().isIdenticalTo(fieldName)) {
            if (result.isSet()) {
              result.clear();
              return TraversalContinuation.doBreak();
            }
            result.set(instanceField);
          }
          return TraversalContinuation.doContinue();
        });
    return result.get();
  }

  private boolean isSupportedMapEntryLiteNewDefaultInstanceCreation(InvokeStatic invoke) {
    if (invoke.arguments().size() != 4) {
      return false;
    }
    return isSupportedMapEntryLiteKeyOrValueType(invoke.getArgument(0).getAliasedValue())
        && isSupportedMapEntryLiteDefaultKeyCreation(invoke.getArgument(1).getAliasedValue())
        && isSupportedMapEntryLiteKeyOrValueType(invoke.getArgument(2).getAliasedValue())
        && isSupportedMapEntryLiteDefaultValueCreation(invoke.getArgument(3).getAliasedValue());
  }

  private boolean isSupportedMapEntryLiteKeyOrValueType(Value value) {
    return !value.isPhi() && value.getDefinition().isStaticGet();
  }

  private boolean isSupportedMapEntryLiteDefaultKeyCreation(Value value) {
    if (value.isPhi()) {
      return false;
    }
    Instruction instruction = value.getDefinition();
    if (instruction.isConstString() || instruction.isStaticGet()) {
      // Allow static gets, such as Boolean.FALSE when a boxed boolean has been rewritten.
      return true;
    }
    if (instruction.isInvokeStatic()) {
      return isBoxedConstant(instruction.asInvokeStatic());
    }
    return false;
  }

  private boolean isSupportedMapEntryLiteDefaultValueCreation(Value value) {
    if (value.isPhi()) {
      return false;
    }
    Instruction instruction = value.getDefinition();
    if (instruction.isConstString() || instruction.isStaticGet()) {
      // Allow all const string and values from any static get.
      return true;
    }
    if (instruction.isInvokeStatic()) {
      InvokeStatic invoke = instruction.asInvokeStatic();
      if (invoke.arguments().isEmpty()) {
        // Allow any static invokes not taking any arguments.
        return true;
      }
      if (invoke.getFirstArgument().isPhi()) {
        return false;
      }
      if (isBoxedConstant(invoke)) {
        // Allow boxed primitives from const.
        return true;
      }
      if (invoke
          .getInvokedMethod()
          .isIdenticalTo(references.dexItemFactory().integerMembers.valueOf)) {
        // Allow any single argument invoke virtual on any object returned by a static get.
        Instruction definition = invoke.getFirstArgument().getAliasedValue().getDefinition();
        return definition.isInvokeVirtual()
            && definition.asInvokeVirtual().arguments().size() == 1
            && !definition.asInvokeVirtual().getFirstArgument().isPhi()
            && definition
                .asInvokeVirtual()
                .getFirstArgument()
                .getAliasedValue()
                .getDefinition()
                .isStaticGet();
      }
    }
    return false;
  }

  private boolean isBoxedConstant(InvokeStatic invoke) {
    DexItemFactory dexItemFactory = references.dexItemFactory();
    DexMethod invokedMethod = invoke.getInvokedMethod();
    return (invokedMethod.isIdenticalTo(dexItemFactory.booleanMembers.valueOf)
            || invokedMethod.isIdenticalTo(dexItemFactory.integerMembers.valueOf)
            || invokedMethod.isIdenticalTo(dexItemFactory.longMembers.valueOf)
            || invokedMethod.isIdenticalTo(dexItemFactory.floatMembers.valueOf)
            || invokedMethod.isIdenticalTo(dexItemFactory.doubleMembers.valueOf))
        && invoke.getFirstArgument().isConstNumber();
  }

  private ProtoObject decodeBoxedConstant(InvokeStatic invoke) {
    assert isBoxedConstant(invoke);
    DexMethod invokedMethod = invoke.getInvokedMethod();
    if (invokedMethod.isIdenticalTo(references.dexItemFactory().booleanMembers.valueOf)) {
      return new ProtoBoxedBooleanObject(
          invoke.getFirstArgument().getConstBoolean(), references.dexItemFactory());
    }
    long value = invoke.getFirstArgument().getDefinition().asConstNumber().getRawValue();
    PrimitiveTypeElement type =
        PrimitiveTypeElement.fromDexType(invokedMethod.getParameter(0), false);
    return new ProtoBoxedPrimitiveObject(invokedMethod, new ProtoConstNumberObject(value, type));
  }

  private ProtoObject decodeMapEntryKeyOrValueType(Instruction instruction)
      throws InvalidRawMessageInfoException {
    if (instruction.isStaticGet()) {
      return new ProtoObjectFromStaticGet(instruction.asStaticGet().getField());
    }
    throw new InvalidRawMessageInfoException();
  }

  private ProtoObject decodeMapEntryDefaultKey(Instruction instruction)
      throws InvalidRawMessageInfoException {
    if (instruction.isConstString()) {
      return new ProtoStringObject(instruction.asConstString().getValue());
    } else if (instruction.isStaticGet()) {
      return new ProtoObjectFromStaticGet(instruction.asStaticGet().getField());
    } else if (instruction.isInvokeStatic() && isBoxedConstant(instruction.asInvokeStatic())) {
      return decodeBoxedConstant(instruction.asInvokeStatic());
    }
    throw new InvalidRawMessageInfoException();
  }

  private ProtoObject decodeMapEntryDefaultValue(Instruction instruction)
      throws InvalidRawMessageInfoException {
    if (instruction.isConstString()) {
      return new ProtoStringObject(instruction.asConstString().getValue());
    } else if (instruction.isStaticGet()) {
      return new ProtoObjectFromStaticGet(instruction.asStaticGet().getField());
    } else if (instruction.isInvokeStatic()) {
      InvokeStatic invoke = instruction.asInvokeStatic();
      if (invoke.arguments().isEmpty()) {
        return new ProtoObjectFromInvokeStatic(invoke.getInvokedMethod());
      } else if (isBoxedConstant(invoke)) {
        return decodeBoxedConstant(invoke);
      } else if (invoke
          .getInvokedMethod()
          .isIdenticalTo(references.dexItemFactory().integerMembers.valueOf)) {
        InvokeVirtual invokeVirtual =
            invoke.getFirstArgument().getAliasedValue().getDefinition().asInvokeVirtual();
        StaticGet staticGet =
            invokeVirtual.getFirstArgument().getAliasedValue().getDefinition().asStaticGet();
        ProtoObject protoObjectFromStaticGet = new ProtoObjectFromStaticGet(staticGet.getField());
        ProtoObject protoObjectFromInvokeVirtual =
            new ProtoObjectFromInvokeVirtual(
                protoObjectFromStaticGet, invokeVirtual.getInvokedMethod());
        return new ProtoBoxedPrimitiveObject(
            invoke.getInvokedMethod(), protoObjectFromInvokeVirtual);
      }
    }
    throw new InvalidRawMessageInfoException();
  }

  private int invalidInfoFailure() throws InvalidRawMessageInfoException {
    throw new InvalidRawMessageInfoException();
  }

  private Value invalidObjectsFailure() throws InvalidRawMessageInfoException {
    throw new InvalidRawMessageInfoException();
  }

  public static ThrowingIntIterator<InvalidRawMessageInfoException> createInfoIterator(
      Value infoValue) throws InvalidRawMessageInfoException {
    if (!infoValue.isPhi() && infoValue.definition.isConstString()) {
      return createInfoIterator(infoValue.definition.asConstString().getValue());
    }
    throw new InvalidRawMessageInfoException();
  }

  /** Returns an iterator that yields the integers that results from decoding the given string. */
  private static ThrowingIntIterator<InvalidRawMessageInfoException> createInfoIterator(
      DexString info) {
    return new ThrowingIntIterator<InvalidRawMessageInfoException>() {

      private final ThrowingCharIterator<UTFDataFormatException> charIterator = info.iterator();

      @Override
      public boolean hasNext() {
        return charIterator.hasNext();
      }

      @Override
      public int nextInt() throws InvalidRawMessageInfoException {
        if (!hasNext()) {
          throw new NoSuchElementException();
        }
        int value = 0;
        int shift = 0;
        while (true) {
          char c;
          try {
            c = charIterator.nextChar();
          } catch (UTFDataFormatException e) {
            throw new InvalidRawMessageInfoException();
          }
          if (c >= 0xD800 && c < 0xE000) {
            throw new InvalidRawMessageInfoException();
          }
          if (c < 0xD800) {
            return value | (c << shift);
          }
          value |= (c & 0x1FFF) << shift;
          shift += 13;
          if (!hasNext()) {
            throw new InvalidRawMessageInfoException();
          }
        }
      }
    };
  }

  static class InvalidRawMessageInfoException extends Exception {}
}
