// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.internal.proto;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;

import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.utils.ZipUtils;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.CodeInspector;
import com.android.tools.r8.utils.codeinspector.MethodSubject;
import com.google.common.collect.ImmutableList;
import com.google.protobuf.ExtensionRegistryLite;
import com.google.protobuf.GeneratedMessageLite;
import com.google.protobuf.GeneratedMessageLite.ExtendableBuilder;
import com.google.protobuf.GeneratedMessageLite.ExtendableMessage;
import com.google.protobuf.GeneratedMessageLite.GeneratedExtension;
import com.google.protobuf.Internal.EnumLiteMap;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import com.google.protobuf.WireFormat.FieldType;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

@RunWith(Parameterized.class)
public class ProtoCheckUtf8ExtensionFactoryTest extends TestBase {

  private static final String GENERATED_MESSAGE_LITE_INTERNAL =
      binaryName(GeneratedMessageLite.class);
  private static final String SINGULAR_7_ARG_DESC =
      "(Lcom/google/protobuf/MessageLite;Ljava/lang/Object;Lcom/google/protobuf/MessageLite;"
          + "Lcom/google/protobuf/Internal$EnumLiteMap;ILcom/google/protobuf/WireFormat$FieldType;"
          + "Ljava/lang/Class;)Lcom/google/protobuf/GeneratedMessageLite$GeneratedExtension;";
  private static final String SINGULAR_8_ARG_DESC =
      "(Lcom/google/protobuf/MessageLite;Ljava/lang/Object;Lcom/google/protobuf/MessageLite;"
          + "Lcom/google/protobuf/Internal$EnumLiteMap;ILcom/google/protobuf/WireFormat$FieldType;"
          + "ZLjava/lang/Class;)Lcom/google/protobuf/GeneratedMessageLite$GeneratedExtension;";
  private static final String REPEATED_7_ARG_DESC =
      "(Lcom/google/protobuf/MessageLite;Lcom/google/protobuf/MessageLite;"
          + "Lcom/google/protobuf/Internal$EnumLiteMap;ILcom/google/protobuf/WireFormat$FieldType;"
          + "ZLjava/lang/Class;)Lcom/google/protobuf/GeneratedMessageLite$GeneratedExtension;";
  private static final String REPEATED_8_ARG_DESC =
      "(Lcom/google/protobuf/MessageLite;Lcom/google/protobuf/MessageLite;"
          + "Lcom/google/protobuf/Internal$EnumLiteMap;ILcom/google/protobuf/WireFormat$FieldType;"
          + "ZZLjava/lang/Class;)Lcom/google/protobuf/GeneratedMessageLite$GeneratedExtension;";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withDefaultDexRuntime().withAllApiLevels().build();
  }

  @Test
  public void testExtensionGraphAndShrinking() throws Exception {
    runTest(false);
  }

  @Test
  public void testSignatureOptimizationsDisabled() throws Exception {
    runTest(true);
  }

  private void runTest(boolean checkSignaturePreservation) throws Exception {
    Path runtimeJar = createProtoRuntimeJarWithCheckUtf8Overloads();
    testForR8(parameters)
        .addProgramFiles(runtimeJar)
        .addKeepRuleFiles(ImmutableList.copyOf(ProtoRuntime.EDITION2023.getKeepRuleFiles()))
        .apply(ProtoRuntime.EDITION2023::workaroundProtoMessageRemoval)
        .addProgramClasses(
            ExtendedWithSingularRequired.class,
            ExtendedWithSingularRequired.Builder.class,
            ExtendedWithRepeatedRequired.class,
            ExtendedWithRepeatedRequired.Builder.class,
            ExtendedWithOptional.class,
            ExtendedWithOptional.Builder.class,
            ExtendedWithStrings.class,
            ExtendedWithStrings.Builder.class,
            SingularRequiredExt.Builder.class,
            RepeatedRequiredExt.Builder.class,
            OptionalOnlyExt.Builder.class,
            RootMessage.class,
            RootMessage.Builder.class,
            TestExtensionRegistry.class,
            Main.class)
        .addProgramClassFileData(
            transformExtensionClass(SingularRequiredExt.class),
            transformExtensionClass(RepeatedRequiredExt.class),
            transformExtensionClass(OptionalOnlyExt.class),
            transformExtensionClass(SingularStringExt.class),
            transformExtensionClass(RepeatedStringExt.class))
        .addKeepMainRule(Main.class)
        .allowAccessModification()
        .allowDiagnosticInfoMessages()
        .allowUnusedDontWarnPatterns()
        .allowUnusedProguardConfigurationRules()
        .enableInliningAnnotations()
        .enableProtoShrinking()
        .applyIf(
            checkSignaturePreservation,
            builder ->
                builder
                    .enableProguardTestOptions()
                    .addKeepRules(
                        "-neverinline class com.google.protobuf.GeneratedMessageLite {"
                            + " com.google.protobuf.GeneratedMessageLite$GeneratedExtension"
                            + " new*GeneratedExtension(...);"
                            + " }"))
        .compile()
        .inspect(
            inspector -> {
              verifyRootMessageFields(inspector);
              if (checkSignaturePreservation) {
                verifyEightArgSignaturesPreserved(inspector);
              }
            })
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("true", "true", "10", "11", "12", "13", "14");
  }

  private void verifyRootMessageFields(CodeInspector inspector) {
    ClassSubject rootMessage = inspector.clazz(RootMessage.class);
    assertThat(rootMessage, isPresent());
    assertThat(rootMessage.uniqueFieldWithOriginalName("singularRequired_"), isPresent());
    assertThat(rootMessage.uniqueFieldWithOriginalName("repeatedRequired_"), isPresent());
    assertThat(rootMessage.uniqueFieldWithOriginalName("optionalOnly_"), isAbsent());
    assertThat(rootMessage.uniqueFieldWithOriginalName("stringOnly_"), isAbsent());
  }

  private void verifyEightArgSignaturesPreserved(CodeInspector inspector) {
    ClassSubject generatedMessageLite = inspector.clazz(GeneratedMessageLite.class);
    assertThat(generatedMessageLite, isPresent());

    MethodSubject singular8 =
        generatedMessageLite.method(
            "com.google.protobuf.GeneratedMessageLite$GeneratedExtension",
            "newSingularGeneratedExtension",
            ImmutableList.of(
                "com.google.protobuf.MessageLite",
                "java.lang.Object",
                "com.google.protobuf.MessageLite",
                "com.google.protobuf.Internal$EnumLiteMap",
                "int",
                "com.google.protobuf.WireFormat$FieldType",
                "boolean",
                "java.lang.Class"));
    assertThat(singular8, isPresent());
    assertEquals(8, singular8.asFoundMethodSubject().getParameters().size());

    MethodSubject repeated8 =
        generatedMessageLite.method(
            "com.google.protobuf.GeneratedMessageLite$GeneratedExtension",
            "newRepeatedGeneratedExtension",
            ImmutableList.of(
                "com.google.protobuf.MessageLite",
                "com.google.protobuf.MessageLite",
                "com.google.protobuf.Internal$EnumLiteMap",
                "int",
                "com.google.protobuf.WireFormat$FieldType",
                "boolean",
                "boolean",
                "java.lang.Class"));
    assertThat(repeated8, isPresent());
    assertEquals(8, repeated8.asFoundMethodSubject().getParameters().size());
  }

  private Path createProtoRuntimeJarWithCheckUtf8Overloads() throws IOException {
    Path originalJar = ProtoRuntime.EDITION2023.getProgramFiles().iterator().next();
    Path outputJar = temp.newFile("libprotobuf_lite_check_utf8.jar").toPath();
    String targetEntry = ZipUtils.zipEntryNameForClass(GeneratedMessageLite.class);
    return ZipUtils.map(
        originalJar,
        outputJar,
        (entry, bytes) ->
            entry.getName().equals(targetEntry) ? addCheckUtf8Overloads(bytes) : bytes);
  }

  private static byte[] addCheckUtf8Overloads(byte[] classBytes) {
    ClassReader reader = new ClassReader(classBytes);
    ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
    ClassVisitor visitor =
        new ClassVisitor(Opcodes.ASM9, writer) {
          @Override
          public void visitEnd() {
            MethodVisitor singular =
                super.visitMethod(
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                    "newSingularGeneratedExtension",
                    SINGULAR_8_ARG_DESC,
                    null,
                    null);
            singular.visitCode();
            singular.visitVarInsn(Opcodes.ALOAD, 0);
            singular.visitVarInsn(Opcodes.ALOAD, 1);
            singular.visitVarInsn(Opcodes.ALOAD, 2);
            singular.visitVarInsn(Opcodes.ALOAD, 3);
            singular.visitVarInsn(Opcodes.ILOAD, 4);
            singular.visitVarInsn(Opcodes.ALOAD, 5);
            singular.visitVarInsn(Opcodes.ALOAD, 7);
            singular.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                GENERATED_MESSAGE_LITE_INTERNAL,
                "newSingularGeneratedExtension",
                SINGULAR_7_ARG_DESC,
                false);
            singular.visitInsn(Opcodes.ARETURN);
            singular.visitMaxs(0, 0);
            singular.visitEnd();

            MethodVisitor repeated =
                super.visitMethod(
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                    "newRepeatedGeneratedExtension",
                    REPEATED_8_ARG_DESC,
                    null,
                    null);
            repeated.visitCode();
            repeated.visitVarInsn(Opcodes.ALOAD, 0);
            repeated.visitVarInsn(Opcodes.ALOAD, 1);
            repeated.visitVarInsn(Opcodes.ALOAD, 2);
            repeated.visitVarInsn(Opcodes.ILOAD, 3);
            repeated.visitVarInsn(Opcodes.ALOAD, 4);
            repeated.visitVarInsn(Opcodes.ILOAD, 5);
            repeated.visitVarInsn(Opcodes.ALOAD, 7);
            repeated.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                GENERATED_MESSAGE_LITE_INTERNAL,
                "newRepeatedGeneratedExtension",
                REPEATED_7_ARG_DESC,
                false);
            repeated.visitInsn(Opcodes.ARETURN);
            repeated.visitMaxs(0, 0);
            repeated.visitEnd();

            super.visitEnd();
          }
        };
    reader.accept(visitor, 0);
    return writer.toByteArray();
  }

  private static byte[] transformExtensionClass(Class<?> clazz) throws IOException {
    String stubOwner = binaryName(ExtensionFactoryStubs.class);
    return transformer(clazz)
        .transformMethodInsnInMethod(
            "<clinit>",
            (opcode, owner, name, descriptor, isInterface, visitor) ->
                visitor.visitMethodInsn(
                    opcode,
                    owner.equals(stubOwner) ? GENERATED_MESSAGE_LITE_INTERNAL : owner,
                    name,
                    descriptor,
                    isInterface))
        .transform();
  }

  // Compile-time stub for the 8-arg GeneratedMessageLite overloads; calls are rewritten to
  // GeneratedMessageLite in <clinit> and this class is not added to R8 inputs.
  static class ExtensionFactoryStubs {

    static <ContainingType extends MessageLite, ExtensionT>
        GeneratedExtension<ContainingType, ExtensionT> newSingularGeneratedExtension(
            ContainingType containingTypeDefaultInstance,
            ExtensionT defaultValue,
            MessageLite messageDefaultInstance,
            EnumLiteMap<?> enumTypeMap,
            int number,
            FieldType type,
            boolean checkUtf8,
            Class<?> singularType) {
      throw new AssertionError();
    }

    static <ContainingType extends MessageLite, ExtensionT>
        GeneratedExtension<ContainingType, ExtensionT> newRepeatedGeneratedExtension(
            ContainingType containingTypeDefaultInstance,
            MessageLite messageDefaultInstance,
            EnumLiteMap<?> enumTypeMap,
            int number,
            FieldType type,
            boolean isPacked,
            boolean checkUtf8,
            Class<?> singularType) {
      throw new AssertionError();
    }
  }

  static final class ExtendedWithSingularRequired
      extends ExtendableMessage<
          ExtendedWithSingularRequired, ExtendedWithSingularRequired.Builder> {

    static final ExtendedWithSingularRequired DEFAULT_INSTANCE = new ExtendedWithSingularRequired();
    private byte memoizedIsInitialized = 2;

    @Override
    protected Object dynamicMethod(MethodToInvoke method, Object arg0, Object arg1) {
      if (method == MethodToInvoke.NEW_MUTABLE_INSTANCE) {
        return new ExtendedWithSingularRequired();
      } else if (method == MethodToInvoke.NEW_BUILDER) {
        return new Builder();
      } else if (method == MethodToInvoke.BUILD_MESSAGE_INFO) {
        return newMessageInfo(DEFAULT_INSTANCE, "\u0004\u0000", null);
      } else if (method == MethodToInvoke.GET_DEFAULT_INSTANCE) {
        return DEFAULT_INSTANCE;
      } else if (method == MethodToInvoke.GET_MEMOIZED_IS_INITIALIZED) {
        return memoizedIsInitialized;
      } else if (method == MethodToInvoke.SET_MEMOIZED_IS_INITIALIZED) {
        memoizedIsInitialized = (byte) (arg0 == null ? 0 : 1);
        return null;
      }
      return null;
    }

    static final class Builder extends ExtendableBuilder<ExtendedWithSingularRequired, Builder> {
      Builder() {
        super(DEFAULT_INSTANCE);
      }
    }
  }

  static final class ExtendedWithRepeatedRequired
      extends ExtendableMessage<
          ExtendedWithRepeatedRequired, ExtendedWithRepeatedRequired.Builder> {

    static final ExtendedWithRepeatedRequired DEFAULT_INSTANCE = new ExtendedWithRepeatedRequired();
    private byte memoizedIsInitialized = 2;

    @Override
    protected Object dynamicMethod(MethodToInvoke method, Object arg0, Object arg1) {
      if (method == MethodToInvoke.NEW_MUTABLE_INSTANCE) {
        return new ExtendedWithRepeatedRequired();
      } else if (method == MethodToInvoke.NEW_BUILDER) {
        return new Builder();
      } else if (method == MethodToInvoke.BUILD_MESSAGE_INFO) {
        return newMessageInfo(DEFAULT_INSTANCE, "\u0004\u0000", null);
      } else if (method == MethodToInvoke.GET_DEFAULT_INSTANCE) {
        return DEFAULT_INSTANCE;
      } else if (method == MethodToInvoke.GET_MEMOIZED_IS_INITIALIZED) {
        return memoizedIsInitialized;
      } else if (method == MethodToInvoke.SET_MEMOIZED_IS_INITIALIZED) {
        memoizedIsInitialized = (byte) (arg0 == null ? 0 : 1);
        return null;
      }
      return null;
    }

    static final class Builder extends ExtendableBuilder<ExtendedWithRepeatedRequired, Builder> {
      Builder() {
        super(DEFAULT_INSTANCE);
      }
    }
  }

  static final class ExtendedWithOptional
      extends ExtendableMessage<ExtendedWithOptional, ExtendedWithOptional.Builder> {

    static final ExtendedWithOptional DEFAULT_INSTANCE = new ExtendedWithOptional();
    private byte memoizedIsInitialized = 2;

    @Override
    protected Object dynamicMethod(MethodToInvoke method, Object arg0, Object arg1) {
      if (method == MethodToInvoke.NEW_MUTABLE_INSTANCE) {
        return new ExtendedWithOptional();
      } else if (method == MethodToInvoke.NEW_BUILDER) {
        return new Builder();
      } else if (method == MethodToInvoke.BUILD_MESSAGE_INFO) {
        return newMessageInfo(DEFAULT_INSTANCE, "\u0004\u0000", null);
      } else if (method == MethodToInvoke.GET_DEFAULT_INSTANCE) {
        return DEFAULT_INSTANCE;
      } else if (method == MethodToInvoke.GET_MEMOIZED_IS_INITIALIZED) {
        return memoizedIsInitialized;
      } else if (method == MethodToInvoke.SET_MEMOIZED_IS_INITIALIZED) {
        memoizedIsInitialized = (byte) (arg0 == null ? 0 : 1);
        return null;
      }
      return null;
    }

    static final class Builder extends ExtendableBuilder<ExtendedWithOptional, Builder> {
      Builder() {
        super(DEFAULT_INSTANCE);
      }
    }
  }

  static final class ExtendedWithStrings
      extends ExtendableMessage<ExtendedWithStrings, ExtendedWithStrings.Builder> {

    static final ExtendedWithStrings DEFAULT_INSTANCE = new ExtendedWithStrings();
    private byte memoizedIsInitialized = 2;

    @Override
    protected Object dynamicMethod(MethodToInvoke method, Object arg0, Object arg1) {
      if (method == MethodToInvoke.NEW_MUTABLE_INSTANCE) {
        return new ExtendedWithStrings();
      } else if (method == MethodToInvoke.NEW_BUILDER) {
        return new Builder();
      } else if (method == MethodToInvoke.BUILD_MESSAGE_INFO) {
        return newMessageInfo(DEFAULT_INSTANCE, "\u0004\u0000", null);
      } else if (method == MethodToInvoke.GET_DEFAULT_INSTANCE) {
        return DEFAULT_INSTANCE;
      } else if (method == MethodToInvoke.GET_MEMOIZED_IS_INITIALIZED) {
        return memoizedIsInitialized;
      } else if (method == MethodToInvoke.SET_MEMOIZED_IS_INITIALIZED) {
        memoizedIsInitialized = (byte) (arg0 == null ? 0 : 1);
        return null;
      }
      return null;
    }

    static final class Builder extends ExtendableBuilder<ExtendedWithStrings, Builder> {
      Builder() {
        super(DEFAULT_INSTANCE);
      }
    }
  }

  static final class SingularRequiredExt
      extends GeneratedMessageLite<SingularRequiredExt, SingularRequiredExt.Builder> {

    static final SingularRequiredExt DEFAULT_INSTANCE = new SingularRequiredExt();
    static final GeneratedExtension<ExtendedWithSingularRequired, SingularRequiredExt> ext =
        ExtensionFactoryStubs.newSingularGeneratedExtension(
            ExtendedWithSingularRequired.DEFAULT_INSTANCE,
            DEFAULT_INSTANCE,
            DEFAULT_INSTANCE,
            null,
            10,
            FieldType.MESSAGE,
            true,
            SingularRequiredExt.class);

    int bitField0_;
    int value_;
    private byte memoizedIsInitialized = 2;

    @Override
    protected Object dynamicMethod(MethodToInvoke method, Object arg0, Object arg1) {
      if (method == MethodToInvoke.NEW_MUTABLE_INSTANCE) {
        return new SingularRequiredExt();
      } else if (method == MethodToInvoke.NEW_BUILDER) {
        return new Builder();
      } else if (method == MethodToInvoke.BUILD_MESSAGE_INFO) {
        return newMessageInfo(
            DEFAULT_INSTANCE,
            "\u0004\u0001\u0000\u0001\u0001\u0001\u0001\u0000\u0000\u0001\u0001\u1504\u0000",
            new Object[] {"bitField0_", "value_"});
      } else if (method == MethodToInvoke.GET_DEFAULT_INSTANCE) {
        return DEFAULT_INSTANCE;
      } else if (method == MethodToInvoke.GET_MEMOIZED_IS_INITIALIZED) {
        return memoizedIsInitialized;
      } else if (method == MethodToInvoke.SET_MEMOIZED_IS_INITIALIZED) {
        memoizedIsInitialized = (byte) (arg0 == null ? 0 : 1);
        return null;
      }
      return null;
    }

    static final class Builder extends GeneratedMessageLite.Builder<SingularRequiredExt, Builder> {
      Builder() {
        super(DEFAULT_INSTANCE);
      }
    }
  }

  static final class RepeatedRequiredExt
      extends GeneratedMessageLite<RepeatedRequiredExt, RepeatedRequiredExt.Builder> {

    static final RepeatedRequiredExt DEFAULT_INSTANCE = new RepeatedRequiredExt();
    static final GeneratedExtension<ExtendedWithRepeatedRequired, List<RepeatedRequiredExt>> ext =
        ExtensionFactoryStubs.newRepeatedGeneratedExtension(
            ExtendedWithRepeatedRequired.DEFAULT_INSTANCE,
            DEFAULT_INSTANCE,
            null,
            11,
            FieldType.MESSAGE,
            false,
            true,
            RepeatedRequiredExt.class);

    int bitField0_;
    int value_;
    private byte memoizedIsInitialized = 2;

    @Override
    protected Object dynamicMethod(MethodToInvoke method, Object arg0, Object arg1) {
      if (method == MethodToInvoke.NEW_MUTABLE_INSTANCE) {
        return new RepeatedRequiredExt();
      } else if (method == MethodToInvoke.NEW_BUILDER) {
        return new Builder();
      } else if (method == MethodToInvoke.BUILD_MESSAGE_INFO) {
        return newMessageInfo(
            DEFAULT_INSTANCE,
            "\u0004\u0001\u0000\u0001\u0001\u0001\u0001\u0000\u0000\u0001\u0001\u1504\u0000",
            new Object[] {"bitField0_", "value_"});
      } else if (method == MethodToInvoke.GET_DEFAULT_INSTANCE) {
        return DEFAULT_INSTANCE;
      } else if (method == MethodToInvoke.GET_MEMOIZED_IS_INITIALIZED) {
        return memoizedIsInitialized;
      } else if (method == MethodToInvoke.SET_MEMOIZED_IS_INITIALIZED) {
        memoizedIsInitialized = (byte) (arg0 == null ? 0 : 1);
        return null;
      }
      return null;
    }

    static final class Builder extends GeneratedMessageLite.Builder<RepeatedRequiredExt, Builder> {
      Builder() {
        super(DEFAULT_INSTANCE);
      }
    }
  }

  static final class OptionalOnlyExt
      extends GeneratedMessageLite<OptionalOnlyExt, OptionalOnlyExt.Builder> {

    static final OptionalOnlyExt DEFAULT_INSTANCE = new OptionalOnlyExt();
    static final GeneratedExtension<ExtendedWithOptional, OptionalOnlyExt> ext =
        ExtensionFactoryStubs.newSingularGeneratedExtension(
            ExtendedWithOptional.DEFAULT_INSTANCE,
            DEFAULT_INSTANCE,
            DEFAULT_INSTANCE,
            null,
            12,
            FieldType.MESSAGE,
            true,
            OptionalOnlyExt.class);

    int bitField0_;
    int value_;

    @Override
    protected Object dynamicMethod(MethodToInvoke method, Object arg0, Object arg1) {
      if (method == MethodToInvoke.NEW_MUTABLE_INSTANCE) {
        return new OptionalOnlyExt();
      } else if (method == MethodToInvoke.NEW_BUILDER) {
        return new Builder();
      } else if (method == MethodToInvoke.BUILD_MESSAGE_INFO) {
        return newMessageInfo(
            DEFAULT_INSTANCE,
            "\u0004\u0001\u0000\u0001\u0001\u0001\u0001\u0000\u0000\u0000\u0001\u1004\u0000",
            new Object[] {"bitField0_", "value_"});
      } else if (method == MethodToInvoke.GET_DEFAULT_INSTANCE) {
        return DEFAULT_INSTANCE;
      } else if (method == MethodToInvoke.GET_MEMOIZED_IS_INITIALIZED) {
        return (byte) 1;
      }
      return null;
    }

    static final class Builder extends GeneratedMessageLite.Builder<OptionalOnlyExt, Builder> {
      Builder() {
        super(DEFAULT_INSTANCE);
      }
    }
  }

  static final class SingularStringExt {
    static final GeneratedExtension<ExtendedWithStrings, String> ext =
        ExtensionFactoryStubs.newSingularGeneratedExtension(
            ExtendedWithStrings.DEFAULT_INSTANCE,
            "",
            null,
            null,
            13,
            FieldType.STRING,
            true,
            String.class);
  }

  static final class RepeatedStringExt {
    static final GeneratedExtension<ExtendedWithStrings, List<String>> ext =
        ExtensionFactoryStubs.newRepeatedGeneratedExtension(
            ExtendedWithStrings.DEFAULT_INSTANCE,
            null,
            null,
            14,
            FieldType.STRING,
            false,
            true,
            String.class);
  }

  static final class RootMessage extends GeneratedMessageLite<RootMessage, RootMessage.Builder> {

    static final RootMessage DEFAULT_INSTANCE = new RootMessage();

    int bitField0_;
    ExtendedWithSingularRequired singularRequired_;
    ExtendedWithRepeatedRequired repeatedRequired_;
    ExtendedWithOptional optionalOnly_;
    ExtendedWithStrings stringOnly_;
    private byte memoizedIsInitialized = 2;

    static RootMessage parseFrom(byte[] data, ExtensionRegistryLite registry)
        throws InvalidProtocolBufferException {
      return parseFrom(DEFAULT_INSTANCE, data, registry);
    }

    @Override
    protected Object dynamicMethod(MethodToInvoke method, Object arg0, Object arg1) {
      if (method == MethodToInvoke.NEW_MUTABLE_INSTANCE) {
        return new RootMessage();
      } else if (method == MethodToInvoke.NEW_BUILDER) {
        return new Builder();
      } else if (method == MethodToInvoke.BUILD_MESSAGE_INFO) {
        return newMessageInfo(
            DEFAULT_INSTANCE,
            "\u0004\u0004\u0000\u0001\u0001\u0004\u0004\u0000\u0000\u0004"
                + "\u0001\u1409\u0000\u0002\u1409\u0001\u0003\u1409\u0002\u0004\u1409\u0003",
            new Object[] {
              "bitField0_", "singularRequired_", "repeatedRequired_", "optionalOnly_", "stringOnly_"
            });
      } else if (method == MethodToInvoke.GET_DEFAULT_INSTANCE) {
        return DEFAULT_INSTANCE;
      } else if (method == MethodToInvoke.GET_MEMOIZED_IS_INITIALIZED) {
        return memoizedIsInitialized;
      } else if (method == MethodToInvoke.SET_MEMOIZED_IS_INITIALIZED) {
        memoizedIsInitialized = (byte) (arg0 == null ? 0 : 1);
        return null;
      }
      return null;
    }

    static final class Builder extends GeneratedMessageLite.Builder<RootMessage, Builder> {
      Builder() {
        super(DEFAULT_INSTANCE);
      }
    }
  }

  static class TestExtensionRegistry {

    @NeverInline
    static GeneratedExtension<?, ?> findLiteExtensionByNumber(
        MessageLite containingTypeDefaultInstance, int fieldNumber) {
      if (containingTypeDefaultInstance == RootMessage.DEFAULT_INSTANCE) {
        return null;
      }
      switch (fieldNumber) {
        case 1:
          return SingularRequiredExt.ext;
        case 2:
          return RepeatedRequiredExt.ext;
        case 3:
          return OptionalOnlyExt.ext;
        case 4:
          return SingularStringExt.ext;
        case 5:
          return RepeatedStringExt.ext;
        default:
          return null;
      }
    }
  }

  static class Main {

    public static void main(String[] args) throws Exception {
      RootMessage root =
          RootMessage.parseFrom(new byte[0], ExtensionRegistryLite.getEmptyRegistry());
      System.out.println(root.isInitialized());
      MessageLite target =
          args.length == 0
              ? ExtendedWithSingularRequired.DEFAULT_INSTANCE
              : RootMessage.DEFAULT_INSTANCE;
      System.out.println(
          TestExtensionRegistry.findLiteExtensionByNumber(target, args.length) == null);
      System.out.println(SingularRequiredExt.ext.getNumber());
      System.out.println(RepeatedRequiredExt.ext.getNumber());
      System.out.println(OptionalOnlyExt.ext.getNumber());
      System.out.println(SingularStringExt.ext.getNumber());
      System.out.println(RepeatedStringExt.ext.getNumber());
    }
  }
}
