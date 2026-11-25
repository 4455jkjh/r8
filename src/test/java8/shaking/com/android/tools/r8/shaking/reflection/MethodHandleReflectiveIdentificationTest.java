// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.shaking.reflection;

import com.android.tools.r8.NeverInline;
import com.android.tools.r8.SingleTestRunResult;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.ToolHelper.DexVm.Version;
import com.android.tools.r8.utils.AndroidApiLevel;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class MethodHandleReflectiveIdentificationTest extends TestBase {

  private static final String DESCRIPTOR_PREFIX =
      "Lcom/android/tools/r8/shaking/reflection/MethodHandleReflectiveIdentificationTest$";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    // MethodHandles.Lookup, MethodType.fromMethodDescriptorString, and the MethodHandle lookup
    // methods were added in Android API level 26 (AndroidApiLevel.O).
    return getTestParameters()
        .withCfRuntimes()
        .withDexRuntimes()
        .withApiLevelsStartingAtIncluding(AndroidApiLevel.O)
        .build();
  }

  private void runReference(Class<?> mainClass, String... expectedLines) throws Exception {
    testForRuntime(parameters)
        .addInnerClasses(getClass())
        .run(parameters.getRuntime(), mainClass)
        .assertSuccessWithOutputLines(expectedLines);
  }

  private void runR8Success(Class<?> mainClass, String... expectedLines) throws Exception {
    testForR8(parameters)
        .addInnerClasses(getClass())
        .addKeepMainRule(mainClass)
        .enableInliningAnnotations()
        .run(parameters.getRuntime(), mainClass)
        .assertSuccessWithOutputLines(expectedLines);
  }

  private void runR8Failure(Class<?> mainClass, Class<? extends Throwable> expectedException)
      throws Exception {
    testForR8(parameters)
        .addInnerClasses(getClass())
        .addKeepMainRule(mainClass)
        .enableInliningAnnotations()
        .run(parameters.getRuntime(), mainClass)
        // TODO(b/588477137): Should succeed with expected output once reflective identification is
        //  supported for MethodHandles.Lookup and MethodType methods.
        .assertFailureWithErrorThatThrows(expectedException);
  }

  @Test
  public void testFindGetterReference() throws Exception {
    runReference(FindGetterMain.class, "42", "getterValue");
  }

  @Test
  public void testFindGetterR8() throws Exception {
    runR8Failure(FindGetterMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindSetterReference() throws Exception {
    runReference(FindSetterMain.class, "42", "setterValue");
  }

  @Test
  public void testFindSetterR8() throws Exception {
    runR8Failure(FindSetterMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindGetterAndSetterUninstantiatedReference() throws Exception {
    runReference(FindGetterAndSetterUninstantiatedMain.class, "ok");
  }

  @Test
  public void testFindGetterAndSetterUninstantiatedR8() throws Exception {
    runR8Failure(FindGetterAndSetterUninstantiatedMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindStaticGetterReference() throws Exception {
    runReference(FindStaticGetterMain.class, "84", "staticGetterValue");
  }

  @Test
  public void testFindStaticGetterR8() throws Exception {
    runR8Failure(FindStaticGetterMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindStaticSetterReference() throws Exception {
    runReference(FindStaticSetterMain.class, "84", "staticSetterValue");
  }

  @Test
  public void testFindStaticSetterR8() throws Exception {
    runR8Failure(FindStaticSetterMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindVirtualReference() throws Exception {
    runReference(FindVirtualMain.class, "pkg:7:arg", "overload:hi");
  }

  @Test
  public void testFindVirtualR8() throws Exception {
    runR8Failure(FindVirtualMain.class, NoSuchMethodException.class);
  }

  @Test
  public void testFindStaticReference() throws Exception {
    runReference(FindStaticMain.class, "static:9:arg", "staticZero");
  }

  @Test
  public void testFindStaticR8() throws Exception {
    runR8Failure(FindStaticMain.class, NoSuchMethodException.class);
  }

  @Test
  public void testFindSpecialReference() throws Exception {
    runReference(FindSpecialMain.class, "sub:5", "base:5", "secret:5");
  }

  @Test
  public void testFindSpecialR8() throws Exception {
    runR8Failure(FindSpecialMain.class, NoSuchMethodException.class);
  }

  @Test
  public void testBindReference() throws Exception {
    runReference(BindMain.class, "bound:13");
  }

  @Test
  public void testBindR8() throws Exception {
    runR8Failure(BindMain.class, NoSuchMethodException.class);
  }

  @Test
  public void testFindConstructorReference() throws Exception {
    runReference(FindConstructorMain.class, "ctor:default", "ctor:7:arg");
  }

  @Test
  public void testFindConstructorR8() throws Exception {
    runR8Failure(FindConstructorMain.class, NoSuchMethodException.class);
  }

  @Test
  public void testUnreflectConstructorReference() throws Exception {
    runReference(
        UnreflectConstructorMain.class,
        "unreflectCtor:default",
        "unreflectCtor:9:arg",
        "unreflectPublicCtor:pub");
  }

  @Test
  public void testUnreflectConstructorR8() throws Exception {
    runR8Failure(UnreflectConstructorMain.class, NoSuchMethodException.class);
  }

  @Test
  public void testUnreflectGetterAndSetterInstantiatedReference() throws Exception {
    runReference(UnreflectGetterAndSetterInstantiatedMain.class, "42", "unreflectSetterValue");
  }

  @Test
  public void testUnreflectGetterAndSetterInstantiatedR8() throws Exception {
    runR8Success(UnreflectGetterAndSetterInstantiatedMain.class, "42", "unreflectSetterValue");
  }

  @Test
  public void testUnreflectGetterAndSetterUninstantiatedReference() throws Exception {
    runReference(UnreflectGetterAndSetterUninstantiatedMain.class, "ok");
  }

  @Test
  public void testUnreflectGetterAndSetterUninstantiatedR8() throws Exception {
    runR8Success(UnreflectGetterAndSetterUninstantiatedMain.class, "ok");
  }

  @Test
  public void testUnreflectMethodReference() throws Exception {
    runReference(UnreflectMethodMain.class, "unreflect:11:arg");
  }

  @Test
  public void testUnreflectMethodR8() throws Exception {
    runR8Success(UnreflectMethodMain.class, "unreflect:11:arg");
  }

  @Test
  public void testUnreflectSpecialSuperReference() throws Exception {
    runReference(UnreflectSpecialSuperMain.class, "sub:6", "base:6");
  }

  @Test
  public void testUnreflectSpecialSuperR8() throws Exception {
    runR8Success(UnreflectSpecialSuperMain.class, "sub:6", "base:6");
  }

  @Test
  public void testUnreflectSpecialPrivateReference() throws Exception {
    runReference(UnreflectSpecialPrivateMain.class, "secret:6:priv");
  }

  @Test
  public void testUnreflectSpecialPrivateR8() throws Exception {
    // TODO(b/588477137): Class.getDeclaredMethod does not disallow access modification, so R8
    //  publicizes the private method into a virtual method, causing ART 8.0 / 8.1 to crash on
    //  Lookup.unreflectSpecial / invokeExact.
    testForR8(parameters)
        .addInnerClasses(getClass())
        .addKeepMainRule(UnreflectSpecialPrivateMain.class)
        .enableInliningAnnotations()
        .run(parameters.getRuntime(), UnreflectSpecialPrivateMain.class)
        .applyIf(
            parameters.isCfRuntime(),
            r -> r.assertSuccessWithOutputLines("secret:6:priv"),
            r ->
                r.applyIfDexRuntime(
                    vm -> vm.isOlderThanOrEqual(Version.DEFAULT),
                    SingleTestRunResult::assertFailure,
                    sr -> sr.assertSuccessWithOutputLines("secret:6:priv")));
  }

  @Test
  public void testMethodTypeFromMethodDescriptorStringReference() throws Exception {
    runReference(MethodTypeFromDescriptorMain.class, "2");
  }

  @Test
  public void testMethodTypeFromMethodDescriptorStringR8() throws Exception {
    runR8Failure(MethodTypeFromDescriptorMain.class, TypeNotPresentException.class);
  }

  @Test
  public void testLookupWithMethodTypeFromMethodDescriptorStringReference() throws Exception {
    runReference(
        LookupWithMethodTypeFromDescriptorMain.class,
        "descVirtual:3:v",
        "descStatic:4:s",
        "descCtor:5:c");
  }

  @Test
  public void testLookupWithMethodTypeFromMethodDescriptorStringR8() throws Exception {
    runR8Failure(LookupWithMethodTypeFromDescriptorMain.class, TypeNotPresentException.class);
  }

  static class GetterHolder {
    private int intField;
    private String strField;

    GetterHolder(int intValue, String strValue) {
      this.intField = intValue;
      this.strField = strValue;
    }

    @NeverInline
    static void run(int v) throws Throwable {
      GetterHolder holder = new GetterHolder(v, "getterValue");
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle getInt = lookup.findGetter(GetterHolder.class, "intField", int.class);
      MethodHandle getStr = lookup.findGetter(GetterHolder.class, "strField", String.class);
      System.out.println((int) getInt.invokeExact(holder));
      System.out.println((String) getStr.invokeExact(holder));
    }
  }

  static class FindGetterMain {
    public static void main(String[] args) throws Throwable {
      GetterHolder.run(args.length + 42);
    }
  }

  static class SetterHolder {
    private int intField;
    private String strField;

    @NeverInline
    static void run() throws Throwable {
      SetterHolder holder = new SetterHolder();
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle setInt = lookup.findSetter(SetterHolder.class, "intField", int.class);
      MethodHandle setStr = lookup.findSetter(SetterHolder.class, "strField", String.class);
      setInt.invokeExact(holder, 42);
      setStr.invokeExact(holder, "setterValue");
      // Read directly in Java; R8 must not constant-fold these to 0 / null.
      System.out.println(holder.intField);
      System.out.println(holder.strField);
    }
  }

  static class FindSetterMain {
    public static void main(String[] args) throws Throwable {
      SetterHolder.run();
    }
  }

  static class UninstantiatedFieldHolder {
    int intField;
    String strField;
  }

  static class FindGetterAndSetterUninstantiatedMain {
    public static void main(String[] args) throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle getter =
          lookup.findGetter(UninstantiatedFieldHolder.class, "intField", int.class);
      MethodHandle setter =
          lookup.findSetter(UninstantiatedFieldHolder.class, "strField", String.class);
      if (getter != null && setter != null) {
        System.out.println("ok");
      }
    }
  }

  static class StaticGetterHolder {
    private static int intField;
    private static String strField;

    @NeverInline
    static void run(int v) throws Throwable {
      intField = v;
      strField = "staticGetterValue";
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle getInt =
          lookup.findStaticGetter(StaticGetterHolder.class, "intField", int.class);
      MethodHandle getStr =
          lookup.findStaticGetter(StaticGetterHolder.class, "strField", String.class);
      System.out.println((int) getInt.invokeExact());
      System.out.println((String) getStr.invokeExact());
    }
  }

  static class FindStaticGetterMain {
    public static void main(String[] args) throws Throwable {
      StaticGetterHolder.run(args.length + 84);
    }
  }

  static class StaticSetterHolder {
    private static int intField;
    private static String strField;

    @NeverInline
    static void run() throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle setInt =
          lookup.findStaticSetter(StaticSetterHolder.class, "intField", int.class);
      MethodHandle setStr =
          lookup.findStaticSetter(StaticSetterHolder.class, "strField", String.class);
      setInt.invokeExact(84);
      setStr.invokeExact("staticSetterValue");
      // Read directly in Java; R8 must not constant-fold these to 0 / null.
      System.out.println(intField);
      System.out.println(strField);
    }
  }

  static class FindStaticSetterMain {
    public static void main(String[] args) throws Throwable {
      StaticSetterHolder.run();
    }
  }

  static class HandleArg {
    final String tag;

    HandleArg(String tag) {
      this.tag = tag;
    }
  }

  static class VirtualTarget {
    String target(int n, HandleArg arg) {
      return "pkg:" + n + ":" + arg.tag;
    }

    String target(String s) {
      return "overload:" + s;
    }
  }

  static class FindVirtualMain {
    public static void main(String[] args) throws Throwable {
      VirtualTarget receiver = new VirtualTarget();
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle mh1 =
          lookup.findVirtual(
              VirtualTarget.class,
              "target",
              MethodType.methodType(String.class, int.class, HandleArg.class));
      MethodHandle mh2 =
          lookup.findVirtual(
              VirtualTarget.class, "target", MethodType.methodType(String.class, String.class));
      System.out.println((String) mh1.invokeExact(receiver, 7, new HandleArg("arg")));
      System.out.println((String) mh2.invokeExact(receiver, "hi"));
    }
  }

  static class StaticTarget {
    private static String compute(int n, HandleArg arg) {
      return "static:" + n + ":" + arg.tag;
    }

    private static String zeroArg() {
      return "staticZero";
    }

    @NeverInline
    static void run() throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle mh1 =
          lookup.findStatic(
              StaticTarget.class,
              "compute",
              MethodType.methodType(String.class, int.class, HandleArg.class));
      MethodHandle mh2 =
          lookup.findStatic(StaticTarget.class, "zeroArg", MethodType.methodType(String.class));
      System.out.println((String) mh1.invokeExact(9, new HandleArg("arg")));
      System.out.println((String) mh2.invokeExact());
    }
  }

  static class FindStaticMain {
    public static void main(String[] args) throws Throwable {
      StaticTarget.run();
    }
  }

  static class SpecialBase {
    String greet(int x) {
      return "base:" + x;
    }
  }

  static class SpecialSub extends SpecialBase {
    @Override
    String greet(int x) {
      return "sub:" + x;
    }

    private String secret(int x) {
      return "secret:" + x;
    }

    @NeverInline
    void runSpecial(int x) throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle superHandle =
          lookup.findSpecial(
              SpecialBase.class,
              "greet",
              MethodType.methodType(String.class, int.class),
              SpecialSub.class);
      MethodHandle privateHandle =
          lookup.findSpecial(
              SpecialSub.class,
              "secret",
              MethodType.methodType(String.class, int.class),
              SpecialSub.class);
      System.out.println((String) superHandle.invokeExact(this, x));
      System.out.println((String) privateHandle.invokeExact(this, x));
    }
  }

  static class FindSpecialMain {
    public static void main(String[] args) throws Throwable {
      SpecialSub sub = new SpecialSub();
      System.out.println(sub.greet(5));
      sub.runSpecial(5);
    }
  }

  static class BindTarget {
    String compute(int x) {
      return "bound:" + x;
    }
  }

  static class BindMain {
    public static void main(String[] args) throws Throwable {
      BindTarget target = new BindTarget();
      MethodHandle mh =
          MethodHandles.lookup()
              .bind(target, "compute", MethodType.methodType(String.class, int.class));
      System.out.println((String) mh.invokeExact(13));
    }
  }

  static class ConstructorTarget {
    final String summary;

    ConstructorTarget() {
      this.summary = "ctor:default";
    }

    ConstructorTarget(int n, HandleArg arg) {
      this.summary = "ctor:" + n + ":" + arg.tag;
    }
  }

  static class FindConstructorMain {
    public static void main(String[] args) throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle defaultCtor =
          lookup.findConstructor(ConstructorTarget.class, MethodType.methodType(void.class));
      MethodHandle paramCtor =
          lookup.findConstructor(
              ConstructorTarget.class,
              MethodType.methodType(void.class, int.class, HandleArg.class));
      ConstructorTarget c1 = (ConstructorTarget) defaultCtor.invokeExact();
      ConstructorTarget c2 = (ConstructorTarget) paramCtor.invokeExact(7, new HandleArg("arg"));
      System.out.println(c1.summary);
      System.out.println(c2.summary);
    }
  }

  public static class UnreflectConstructorTarget {
    final String summary;

    UnreflectConstructorTarget() {
      this.summary = "unreflectCtor:default";
    }

    UnreflectConstructorTarget(int n, HandleArg arg) {
      this.summary = "unreflectCtor:" + n + ":" + arg.tag;
    }

    public UnreflectConstructorTarget(String s) {
      this.summary = "unreflectPublicCtor:" + s;
    }
  }

  static class UnreflectConstructorMain {
    public static void main(String[] args) throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle c1 =
          lookup.unreflectConstructor(UnreflectConstructorTarget.class.getDeclaredConstructor());
      MethodHandle c2 =
          lookup.unreflectConstructor(
              UnreflectConstructorTarget.class.getDeclaredConstructor(int.class, HandleArg.class));
      MethodHandle c3 =
          lookup.unreflectConstructor(
              UnreflectConstructorTarget.class.getConstructor(String.class));
      System.out.println(((UnreflectConstructorTarget) c1.invokeExact()).summary);
      System.out.println(
          ((UnreflectConstructorTarget) c2.invokeExact(9, new HandleArg("arg"))).summary);
      System.out.println(((UnreflectConstructorTarget) c3.invokeExact("pub")).summary);
    }
  }

  static class InstantiatedUnreflectFieldHolder {
    private int intField;
    private String strField;

    InstantiatedUnreflectFieldHolder(int intValue) {
      this.intField = intValue;
    }

    @NeverInline
    static void run(int v) throws Throwable {
      InstantiatedUnreflectFieldHolder holder = new InstantiatedUnreflectFieldHolder(v);
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle getInt =
          lookup.unreflectGetter(
              InstantiatedUnreflectFieldHolder.class.getDeclaredField("intField"));
      MethodHandle setStr =
          lookup.unreflectSetter(
              InstantiatedUnreflectFieldHolder.class.getDeclaredField("strField"));
      setStr.invokeExact(holder, "unreflectSetterValue");
      System.out.println((int) getInt.invokeExact(holder));
      System.out.println(holder.strField);
    }
  }

  static class UnreflectGetterAndSetterInstantiatedMain {
    public static void main(String[] args) throws Throwable {
      InstantiatedUnreflectFieldHolder.run(args.length + 42);
    }
  }

  static class UninstantiatedUnreflectFieldHolder {
    int intField;
    String strField;
  }

  static class UnreflectGetterAndSetterUninstantiatedMain {
    public static void main(String[] args) throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodHandle getter =
          lookup.unreflectGetter(
              UninstantiatedUnreflectFieldHolder.class.getDeclaredField("intField"));
      MethodHandle setter =
          lookup.unreflectSetter(
              UninstantiatedUnreflectFieldHolder.class.getDeclaredField("strField"));
      if (getter != null && setter != null) {
        System.out.println("ok");
      }
    }
  }

  static class UnreflectMethodTarget {
    private String compute(int n, HandleArg arg) {
      return "unreflect:" + n + ":" + arg.tag;
    }

    @NeverInline
    static void run() throws Throwable {
      UnreflectMethodTarget receiver = new UnreflectMethodTarget();
      MethodHandle mh =
          MethodHandles.lookup()
              .unreflect(
                  UnreflectMethodTarget.class.getDeclaredMethod(
                      "compute", int.class, HandleArg.class));
      System.out.println((String) mh.invokeExact(receiver, 11, new HandleArg("arg")));
    }
  }

  static class UnreflectMethodMain {
    public static void main(String[] args) throws Throwable {
      UnreflectMethodTarget.run();
    }
  }

  static class UnreflectSpecialBase {
    String greet(int x) {
      return "base:" + x;
    }
  }

  static class UnreflectSpecialSub extends UnreflectSpecialBase {
    @Override
    String greet(int x) {
      return "sub:" + x;
    }

    @NeverInline
    void runSuperSpecial(int x) throws Throwable {
      MethodHandle superHandle =
          MethodHandles.lookup()
              .unreflectSpecial(
                  UnreflectSpecialBase.class.getDeclaredMethod("greet", int.class),
                  UnreflectSpecialSub.class);
      System.out.println((String) superHandle.invokeExact(this, x));
    }
  }

  static class UnreflectSpecialSuperMain {
    public static void main(String[] args) throws Throwable {
      UnreflectSpecialSub sub = new UnreflectSpecialSub();
      System.out.println(sub.greet(6));
      sub.runSuperSpecial(6);
    }
  }

  static class UnreflectSpecialPrivateHolder {
    private final String tag;

    UnreflectSpecialPrivateHolder(String tag) {
      this.tag = tag;
    }

    private String secret(int x) {
      return "secret:" + x + ":" + tag;
    }

    @NeverInline
    void runPrivateSpecial(int x) throws Throwable {
      MethodHandle privateHandle =
          MethodHandles.lookup()
              .unreflectSpecial(
                  UnreflectSpecialPrivateHolder.class.getDeclaredMethod("secret", int.class),
                  UnreflectSpecialPrivateHolder.class);
      System.out.println((String) privateHandle.invokeExact(this, x));
    }
  }

  static class UnreflectSpecialPrivateMain {
    public static void main(String[] args) throws Throwable {
      new UnreflectSpecialPrivateHolder("priv").runPrivateSpecial(6);
    }
  }

  static class DescriptorParam {}

  static class DescriptorReturn {}

  static class MethodTypeFromDescriptorMain {
    public static void main(String[] args) {
      MethodType mt =
          MethodType.fromMethodDescriptorString(
              "("
                  + DESCRIPTOR_PREFIX
                  + "DescriptorParam;I)"
                  + DESCRIPTOR_PREFIX
                  + "DescriptorReturn;",
              MethodTypeFromDescriptorMain.class.getClassLoader());
      System.out.println(mt.parameterCount());
    }
  }

  static class DescriptorLookupTarget {
    final String summary;

    DescriptorLookupTarget(int n, HandleArg arg) {
      this.summary = "descCtor:" + n + ":" + arg.tag;
    }

    String virtualMethod(int n, HandleArg arg) {
      return "descVirtual:" + n + ":" + arg.tag;
    }

    static String staticMethod(int n, HandleArg arg) {
      return "descStatic:" + n + ":" + arg.tag;
    }
  }

  static class LookupWithMethodTypeFromDescriptorMain {
    public static void main(String[] args) throws Throwable {
      ClassLoader loader = LookupWithMethodTypeFromDescriptorMain.class.getClassLoader();
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      MethodType stringReturnType =
          MethodType.fromMethodDescriptorString(
              "(I" + DESCRIPTOR_PREFIX + "HandleArg;)Ljava/lang/String;", loader);
      MethodType voidReturnType =
          MethodType.fromMethodDescriptorString("(I" + DESCRIPTOR_PREFIX + "HandleArg;)V", loader);
      MethodHandle ctor = lookup.findConstructor(DescriptorLookupTarget.class, voidReturnType);
      DescriptorLookupTarget instance =
          (DescriptorLookupTarget) ctor.invokeExact(5, new HandleArg("c"));
      MethodHandle virtualMh =
          lookup.findVirtual(DescriptorLookupTarget.class, "virtualMethod", stringReturnType);
      MethodHandle staticMh =
          lookup.findStatic(DescriptorLookupTarget.class, "staticMethod", stringReturnType);
      System.out.println((String) virtualMh.invokeExact(instance, 3, new HandleArg("v")));
      System.out.println((String) staticMh.invokeExact(4, new HandleArg("s")));
      System.out.println(instance.summary);
    }
  }
}
