// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.optimize.checkcast.testclasses;

public class SafeCheckCastBeforeProtectedAccessTestClasses {

  public static class GrandParent {

    protected int field = 42;

    public int getField() {
      return field;
    }

    protected final String inheritedProtectedMethod() {
      return "inheritedProtectedMethod";
    }
  }

  public static class Parent extends GrandParent {

    protected String directProtectedMethod() {
      return "directProtectedMethod";
    }

    public String publicMethod() {
      return "publicMethod";
    }
  }
}
