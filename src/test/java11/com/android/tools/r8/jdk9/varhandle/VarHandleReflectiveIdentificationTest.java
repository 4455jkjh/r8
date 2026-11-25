// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.jdk9.varhandle;

import com.android.tools.r8.JdkClassFileProvider;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.TestRuntime.CfVm;
import com.android.tools.r8.utils.AndroidApiLevel;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

@RunWith(Parameterized.class)
public class VarHandleReflectiveIdentificationTest extends TestBase {

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    // MethodHandles.Lookup.findVarHandle, findStaticVarHandle, unreflectVarHandle, and
    // MethodHandles.privateLookupIn were added in Android API level 33 (AndroidApiLevel.T).
    return getTestParameters()
        .withCfRuntimesStartingFromIncluding(CfVm.JDK11)
        .withDexRuntimes()
        .withApiLevelsStartingAtIncluding(AndroidApiLevel.T)
        .build();
  }

  private void runReference(Class<?> mainClass, String... expectedLines) throws Exception {
    testForRuntime(parameters)
        .addInnerClassesAndStrippedOuter(getClass())
        .run(parameters.getRuntime(), mainClass)
        .assertSuccessWithOutputLines(expectedLines);
  }

  private void runR8Success(Class<?> mainClass, String... expectedLines) throws Exception {
    testForR8(parameters)
        .addInnerClassesAndStrippedOuter(getClass())
        // Default for CF is JDK-8 rt.jar which has no definition of VarHandle.
        .applyIf(
            parameters.isCfRuntime(),
            b -> b.addLibraryProvider(JdkClassFileProvider.fromSystemJdk()))
        .addKeepMainRule(mainClass)
        .enableInliningAnnotations()
        .run(parameters.getRuntime(), mainClass)
        .assertSuccessWithOutputLines(expectedLines);
  }

  private void runR8Failure(Class<?> mainClass, Class<? extends Throwable> expectedException)
      throws Exception {
    testForR8(parameters)
        .addInnerClassesAndStrippedOuter(getClass())
        // Default for CF is JDK-8 rt.jar which has no definition of VarHandle.
        .applyIf(
            parameters.isCfRuntime(),
            b -> b.addLibraryProvider(JdkClassFileProvider.fromSystemJdk()))
        .addKeepMainRule(mainClass)
        .enableInliningAnnotations()
        .run(parameters.getRuntime(), mainClass)
        // TODO(b/588477137): Should succeed with expected output once reflective identification is
        //  supported for VarHandle lookups.
        .assertFailureWithErrorThatThrows(expectedException);
  }

  @Test
  public void testFindVarHandleReference() throws Exception {
    runReference(FindVarHandleMain.class, "42", "updated");
  }

  @Test
  public void testFindVarHandleR8() throws Exception {
    runR8Failure(FindVarHandleMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindVarHandleUninstantiatedReference() throws Exception {
    runReference(FindVarHandleUninstantiatedMain.class, "ok");
  }

  @Test
  public void testFindVarHandleUninstantiatedR8() throws Exception {
    runR8Failure(FindVarHandleUninstantiatedMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindVarHandleInClinitReference() throws Exception {
    runReference(FindVarHandleInClinitMain.class, "42", "updated");
  }

  @Test
  public void testFindVarHandleInClinitR8() throws Exception {
    runR8Failure(FindVarHandleInClinitMain.class, ExceptionInInitializerError.class);
  }

  @Test
  public void testFindVarHandleDirectReadReference() throws Exception {
    runReference(FindVarHandleDirectReadMain.class, "42", "hello");
  }

  @Test
  public void testFindVarHandleDirectReadR8() throws Exception {
    runR8Failure(FindVarHandleDirectReadMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindVarHandleDirectWriteReference() throws Exception {
    runReference(FindVarHandleDirectWriteMain.class, "99", "initial");
  }

  @Test
  public void testFindVarHandleDirectWriteR8() throws Exception {
    runR8Failure(FindVarHandleDirectWriteMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindStaticVarHandleReference() throws Exception {
    runReference(FindStaticVarHandleMain.class, "123456789", "staticUpdated");
  }

  @Test
  public void testFindStaticVarHandleR8() throws Exception {
    runR8Failure(FindStaticVarHandleMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindStaticVarHandleDirectReadReference() throws Exception {
    runReference(FindStaticVarHandleDirectReadMain.class, "987654321", "staticHello");
  }

  @Test
  public void testFindStaticVarHandleDirectReadR8() throws Exception {
    runR8Failure(FindStaticVarHandleDirectReadMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testFindStaticVarHandleDirectWriteReference() throws Exception {
    runReference(FindStaticVarHandleDirectWriteMain.class, "77", "writtenDirectly");
  }

  @Test
  public void testFindStaticVarHandleDirectWriteR8() throws Exception {
    runR8Failure(FindStaticVarHandleDirectWriteMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testPrivateLookupInVarHandleReference() throws Exception {
    runReference(PrivateLookupInVarHandleMain.class, "11", "22");
  }

  @Test
  public void testPrivateLookupInVarHandleR8() throws Exception {
    runR8Failure(PrivateLookupInVarHandleMain.class, NoSuchFieldException.class);
  }

  @Test
  public void testUnreflectVarHandleInstantiatedReference() throws Exception {
    runReference(UnreflectVarHandleInstantiatedMain.class, "55", "66");
  }

  @Test
  public void testUnreflectVarHandleInstantiatedR8() throws Exception {
    runR8Success(UnreflectVarHandleInstantiatedMain.class, "55", "66");
  }

  @Test
  public void testUnreflectVarHandleUninstantiatedReference() throws Exception {
    runReference(UnreflectVarHandleUninstantiatedMain.class, "ok");
  }

  @Test
  public void testUnreflectVarHandleUninstantiatedR8() throws Exception {
    runR8Success(UnreflectVarHandleUninstantiatedMain.class, "ok");
  }

  static class InstanceOnlyHolder {
    private int intField;
    private String strField;

    @NeverInline
    static void run() throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      VarHandle intVh = lookup.findVarHandle(InstanceOnlyHolder.class, "intField", int.class);
      VarHandle strVh = lookup.findVarHandle(InstanceOnlyHolder.class, "strField", String.class);
      InstanceOnlyHolder holder = new InstanceOnlyHolder();
      intVh.set(holder, 40);
      intVh.compareAndSet(holder, 40, 42);
      strVh.compareAndSet(holder, null, "updated");
      System.out.println((int) intVh.get(holder));
      System.out.println((String) strVh.get(holder));
    }
  }

  static class FindVarHandleMain {
    public static void main(String[] args) throws Throwable {
      InstanceOnlyHolder.run();
    }
  }

  static class UninstantiatedVarHandleHolder {
    int intField;
  }

  static class FindVarHandleUninstantiatedMain {
    public static void main(String[] args) throws Throwable {
      VarHandle vh =
          MethodHandles.lookup()
              .findVarHandle(UninstantiatedVarHandleHolder.class, "intField", int.class);
      if (vh != null) {
        System.out.println("ok");
      }
    }
  }

  static class ClinitVarHandleHolder {
    private static final VarHandle INT_VH;
    private static final VarHandle STR_VH;

    static {
      try {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        INT_VH = lookup.findVarHandle(ClinitVarHandleHolder.class, "intField", int.class);
        STR_VH = lookup.findVarHandle(ClinitVarHandleHolder.class, "strField", String.class);
      } catch (ReflectiveOperationException e) {
        throw new ExceptionInInitializerError(e);
      }
    }

    private int intField;
    private String strField;

    @NeverInline
    static void run() {
      ClinitVarHandleHolder holder = new ClinitVarHandleHolder();
      INT_VH.set(holder, 42);
      STR_VH.compareAndSet(holder, null, "updated");
      System.out.println(holder.intField);
      System.out.println(holder.strField);
    }
  }

  static class FindVarHandleInClinitMain {
    public static void main(String[] args) {
      ClinitVarHandleHolder.run();
    }
  }

  static class InstanceDirectReadHolder {
    private int intField;
    private String strField;

    @NeverInline
    static void run() throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      VarHandle intVh = lookup.findVarHandle(InstanceDirectReadHolder.class, "intField", int.class);
      VarHandle strVh =
          lookup.findVarHandle(InstanceDirectReadHolder.class, "strField", String.class);
      InstanceDirectReadHolder holder = new InstanceDirectReadHolder();
      intVh.set(holder, 42);
      strVh.compareAndSet(holder, null, "hello");
      // Read directly in Java; R8 must not constant-fold these to 0 / null.
      System.out.println(holder.intField);
      System.out.println(holder.strField);
    }
  }

  static class FindVarHandleDirectReadMain {
    public static void main(String[] args) throws Throwable {
      InstanceDirectReadHolder.run();
    }
  }

  static class InstanceDirectWriteHolder {
    private int intField;
    private String strField;

    InstanceDirectWriteHolder(int intValue, String strValue) {
      this.intField = intValue;
      this.strField = strValue;
    }

    @NeverInline
    static void run(int v) throws Throwable {
      InstanceDirectWriteHolder holder = new InstanceDirectWriteHolder(v, "initial");
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      VarHandle intVh =
          lookup.findVarHandle(InstanceDirectWriteHolder.class, "intField", int.class);
      VarHandle strVh =
          lookup.findVarHandle(InstanceDirectWriteHolder.class, "strField", String.class);
      System.out.println((int) intVh.get(holder));
      System.out.println((String) strVh.get(holder));
    }
  }

  static class FindVarHandleDirectWriteMain {
    public static void main(String[] args) throws Throwable {
      InstanceDirectWriteHolder.run(args.length + 99);
    }
  }

  static class StaticOnlyHolder {
    private static long longField;
    private static String strField;

    @NeverInline
    static void run() throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      VarHandle longVh =
          lookup.findStaticVarHandle(StaticOnlyHolder.class, "longField", long.class);
      VarHandle strVh =
          lookup.findStaticVarHandle(StaticOnlyHolder.class, "strField", String.class);
      longVh.set(123456789L);
      strVh.compareAndSet(null, "staticUpdated");
      System.out.println((long) longVh.get());
      System.out.println((String) strVh.get());
    }
  }

  static class FindStaticVarHandleMain {
    public static void main(String[] args) throws Throwable {
      StaticOnlyHolder.run();
    }
  }

  static class StaticDirectReadHolder {
    private static long longField;
    private static String strField;

    @NeverInline
    static void run() throws Throwable {
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      VarHandle longVh =
          lookup.findStaticVarHandle(StaticDirectReadHolder.class, "longField", long.class);
      VarHandle strVh =
          lookup.findStaticVarHandle(StaticDirectReadHolder.class, "strField", String.class);
      longVh.set(987654321L);
      strVh.compareAndSet(null, "staticHello");
      // Read directly in Java; R8 must not constant-fold these to 0L / null.
      System.out.println(longField);
      System.out.println(strField);
    }
  }

  static class FindStaticVarHandleDirectReadMain {
    public static void main(String[] args) throws Throwable {
      StaticDirectReadHolder.run();
    }
  }

  static class StaticDirectWriteHolder {
    private static int intField;
    private static String strField;

    @NeverInline
    static void run(int v) throws Throwable {
      intField = v;
      strField = "writtenDirectly";
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      VarHandle intVh =
          lookup.findStaticVarHandle(StaticDirectWriteHolder.class, "intField", int.class);
      VarHandle strVh =
          lookup.findStaticVarHandle(StaticDirectWriteHolder.class, "strField", String.class);
      System.out.println((int) intVh.get());
      System.out.println((String) strVh.get());
    }
  }

  static class FindStaticVarHandleDirectWriteMain {
    public static void main(String[] args) throws Throwable {
      StaticDirectWriteHolder.run(args.length + 77);
    }
  }

  static class PackagePrivateHolder {
    int instanceField;
    static int staticField;
  }

  static class PrivateLookupInVarHandleMain {
    public static void main(String[] args) throws Throwable {
      MethodHandles.Lookup lookup =
          MethodHandles.privateLookupIn(PackagePrivateHolder.class, MethodHandles.lookup());
      VarHandle instanceVh =
          lookup.findVarHandle(PackagePrivateHolder.class, "instanceField", int.class);
      VarHandle staticVh =
          lookup.findStaticVarHandle(PackagePrivateHolder.class, "staticField", int.class);
      PackagePrivateHolder holder = new PackagePrivateHolder();
      instanceVh.set(holder, 11);
      staticVh.set(22);
      System.out.println(holder.instanceField);
      System.out.println(PackagePrivateHolder.staticField);
    }
  }

  static class InstantiatedUnreflectVarHandleHolder {
    private int intField;
    private static int staticField;

    @NeverInline
    static void run() throws Throwable {
      InstantiatedUnreflectVarHandleHolder holder = new InstantiatedUnreflectVarHandleHolder();
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      VarHandle intVh =
          lookup.unreflectVarHandle(
              InstantiatedUnreflectVarHandleHolder.class.getDeclaredField("intField"));
      VarHandle staticVh =
          lookup.unreflectVarHandle(
              InstantiatedUnreflectVarHandleHolder.class.getDeclaredField("staticField"));
      intVh.set(holder, 55);
      staticVh.set(66);
      System.out.println(holder.intField);
      System.out.println(staticField);
    }
  }

  static class UnreflectVarHandleInstantiatedMain {
    public static void main(String[] args) throws Throwable {
      InstantiatedUnreflectVarHandleHolder.run();
    }
  }

  static class UninstantiatedUnreflectVarHandleHolder {
    int intField;
  }

  static class UnreflectVarHandleUninstantiatedMain {
    public static void main(String[] args) throws Throwable {
      VarHandle vh =
          MethodHandles.lookup()
              .unreflectVarHandle(
                  UninstantiatedUnreflectVarHandleHolder.class.getDeclaredField("intField"));
      if (vh != null) {
        System.out.println("ok");
      }
    }
  }
}
