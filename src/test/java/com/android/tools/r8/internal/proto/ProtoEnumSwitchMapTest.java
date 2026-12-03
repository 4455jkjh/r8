// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.internal.proto;

import static com.android.tools.r8.utils.codeinspector.Matchers.isAbsent;
import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;

import com.android.tools.r8.NeverInline;
import com.android.tools.r8.R8TestBuilder;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.google.protobuf.GeneratedMessageLite;
import com.google.protobuf.Internal.EnumLite;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class ProtoEnumSwitchMapTest extends TestBase {

  private static final String SWITCHMAP_CLASS_NAME =
      ProtoEnumSwitchMapTest.class.getTypeName() + "$1";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  private static void addProtoLiteRuntime(R8TestBuilder<?, ?, ?> builder) {
    builder
        .addProgramFiles(ProtoRuntime.LEGACY.getProgramFiles())
        .addProgramClasses(ProtoHolderMessage.class, ProtoHolderMessage.Builder.class)
        .addKeepRules(
            "-keep,allowobfuscation class "
                + ProtoHolderMessage.class.getTypeName()
                + " { static *** DEFAULT_INSTANCE; }");
  }

  private Class<?> getSwitchMapClass() throws ClassNotFoundException {
    return Class.forName(SWITCHMAP_CLASS_NAME, false, getClass().getClassLoader());
  }

  @Test
  public void testProtoShrinkingRemovesSwitchMapForPinnedProtoEnum() throws Exception {
    testForR8(parameters)
        .apply(ProtoEnumSwitchMapTest::addProtoLiteRuntime)
        .addProgramClasses(Main.class, MyProtoEnum.class, OtherProtoEnum.class, getSwitchMapClass())
        .addKeepMainRule(Main.class)
        .addKeepRules(
            "-keep,allowshrinking class "
                + MyProtoEnum.class.getTypeName()
                + " { static <fields>; }")
        .enableInliningAnnotations()
        .enableProtoShrinking()
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("foo", "bar", "baz", "qux", "quux", "10", "1")
        .inspect(
            inspector -> {
              assertThat(inspector.clazz(MyProtoEnum.class), isPresent());
              assertThat(inspector.clazz(SWITCHMAP_CLASS_NAME), isAbsent());
            });
  }

  @Test
  public void testProtoShrinkingRemovesSwitchMapForSinglePinnedProtoEnum() throws Exception {
    testForR8(parameters)
        .apply(ProtoEnumSwitchMapTest::addProtoLiteRuntime)
        .addProgramClasses(SingleEnumMain.class, MyProtoEnum.class, getSwitchMapClass())
        .addKeepMainRule(SingleEnumMain.class)
        .addKeepRules(
            "-keep,allowshrinking class "
                + MyProtoEnum.class.getTypeName()
                + " { static <fields>; }")
        .enableInliningAnnotations()
        .enableProtoShrinking()
        .run(parameters.getRuntime(), SingleEnumMain.class)
        .assertSuccessWithOutputLines("foo", "bar", "baz", "qux", "quux")
        .inspect(
            inspector -> {
              assertThat(inspector.clazz(MyProtoEnum.class), isPresent());
              assertThat(inspector.clazz(SWITCHMAP_CLASS_NAME), isAbsent());
            });
  }

  @Test
  public void testSwitchMapRetainedWithoutProtoShrinking() throws Exception {
    testForR8(parameters)
        .apply(ProtoEnumSwitchMapTest::addProtoLiteRuntime)
        .addProgramClasses(Main.class, MyProtoEnum.class, OtherProtoEnum.class, getSwitchMapClass())
        .addKeepMainRule(Main.class)
        .addKeepRules(
            "-keep,allowshrinking class "
                + MyProtoEnum.class.getTypeName()
                + " { static <fields>; }")
        .enableInliningAnnotations()
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("foo", "bar", "baz", "qux", "quux", "10", "1")
        .inspect(
            inspector -> {
              assertThat(inspector.clazz(MyProtoEnum.class), isPresent());
              assertThat(inspector.clazz(SWITCHMAP_CLASS_NAME), isPresent());
            });
  }

  static final class ProtoHolderMessage
      extends GeneratedMessageLite<ProtoHolderMessage, ProtoHolderMessage.Builder> {

    static final ProtoHolderMessage DEFAULT_INSTANCE = new ProtoHolderMessage();

    @Override
    protected Object dynamicMethod(MethodToInvoke method, Object arg0, Object arg1) {
      if (method == MethodToInvoke.NEW_MUTABLE_INSTANCE) {
        return new ProtoHolderMessage();
      }
      if (method == MethodToInvoke.NEW_BUILDER) {
        return new Builder();
      }
      if (method == MethodToInvoke.GET_MEMOIZED_IS_INITIALIZED) {
        return (byte) 1;
      }
      if (method == MethodToInvoke.GET_DEFAULT_INSTANCE) {
        return DEFAULT_INSTANCE;
      }
      return null;
    }

    static final class Builder extends GeneratedMessageLite.Builder<ProtoHolderMessage, Builder> {
      Builder() {
        super(DEFAULT_INSTANCE);
      }
    }
  }

  public enum MyProtoEnum implements EnumLite {
    FOO(10),
    BAR(20),
    BAZ(30),
    QUX(40),
    QUUX(50);

    private final int value;

    MyProtoEnum(int value) {
      this.value = value;
    }

    @Override
    public final int getNumber() {
      return value;
    }

    @NeverInline
    public static MyProtoEnum forNumber(int value) {
      switch (value) {
        case 10:
          return FOO;
        case 20:
          return BAR;
        case 30:
          return BAZ;
        case 40:
          return QUX;
        case 50:
          return QUUX;
        default:
          return null;
      }
    }
  }

  public enum OtherProtoEnum implements EnumLite {
    ONE(1);

    private final int value;

    OtherProtoEnum(int value) {
      this.value = value;
    }

    @Override
    public final int getNumber() {
      return value;
    }
  }

  public static class Main {

    @NeverInline
    private static MyProtoEnum getEnum(int value) {
      return MyProtoEnum.forNumber(value);
    }

    @NeverInline
    private static int getProtoNumber(EnumLite enumLite) {
      return enumLite.getNumber();
    }

    public static void main(String[] args) {
      for (int number : new int[] {10, 20, 30, 40, 50}) {
        switch (getEnum(number)) {
          case FOO:
            System.out.println("foo");
            break;
          case BAR:
            System.out.println("bar");
            break;
          case BAZ:
            System.out.println("baz");
            break;
          case QUX:
            System.out.println("qux");
            break;
          case QUUX:
            System.out.println("quux");
            break;
        }
      }
      System.out.println(getProtoNumber(MyProtoEnum.FOO));
      System.out.println(getProtoNumber(OtherProtoEnum.ONE));
    }
  }

  public static class SingleEnumMain {

    @NeverInline
    private static MyProtoEnum getEnum(int value) {
      return MyProtoEnum.forNumber(value);
    }

    public static void main(String[] args) {
      for (int number : new int[] {10, 20, 30, 40, 50}) {
        switch (getEnum(number)) {
          case FOO:
            System.out.println("foo");
            break;
          case BAR:
            System.out.println("bar");
            break;
          case BAZ:
            System.out.println("baz");
            break;
          case QUX:
            System.out.println("qux");
            break;
          case QUUX:
            System.out.println("quux");
            break;
        }
      }
    }
  }
}
