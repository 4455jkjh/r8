// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.optimize.unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

public class SyntheticUnsafeMethodTemplates {

  public static UnsafeStub unsafe;

  public static void classInitializer() {
    Field theUnsafeField = null;
    try {
      theUnsafeField = UnsafeStub.class.getDeclaredField("theUnsafe");
    } catch (NoSuchFieldException e) {
      for (Field field : UnsafeStub.class.getDeclaredFields()) {
        if (Modifier.isStatic(field.getModifiers())
            && UnsafeStub.class.isAssignableFrom(field.getType())) {
          theUnsafeField = field;
          break;
        }
      }
      if (theUnsafeField == null) {
        throw new UnsupportedOperationException("Couldn't find the Unsafe", e);
      }
    }
    theUnsafeField.setAccessible(true);
    try {
      unsafe = (UnsafeStub) theUnsafeField.get(null);
    } catch (IllegalAccessException e) {
      throw new RuntimeException(e);
    }
  }

  public static Object getAndSet(Object o, long offset, Object newValue) {
    Object v;
    do {
      v = unsafe.getObjectVolatile(o, offset);
    } while (!unsafe.compareAndSwapObject(o, offset, v, newValue));
    return v;
  }

  public static void storeStoreFence() {
    if (AndroidOsBuildVersionStub.SDK_INT >= 33) {
      VarHandleStub.storeStoreFence();
    } else {
      unsafe.storeFence();
    }
  }

  public static void storeStoreFenceWithUnsafe() {
    unsafe.storeFence();
  }

  // This class exists so references can be rewritten into android.os.Build$VERSION.
  public static class AndroidOsBuildVersionStub {

    public static int SDK_INT;
  }

  // This class exists so references can be rewritten into sun.misc.Unsafe.
  public static class UnsafeStub {

    public Object getObjectVolatile(Object obj, long offset) {
      throw new RuntimeException("Stub called.");
    }

    public boolean compareAndSwapObject(
        Object receiver, long offset, Object expect, Object update) {
      throw new RuntimeException("Stub called.");
    }

    public void storeFence() {}
  }

  // This class exists so references can be rewritten into java.lang.invoke.VarHandle.
  public static class VarHandleStub {

    public static void storeStoreFence() {}
  }
}
