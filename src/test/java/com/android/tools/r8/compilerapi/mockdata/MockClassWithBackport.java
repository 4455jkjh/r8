// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.compilerapi.mockdata;

// Class to use as data for the compilation.
public class MockClassWithBackport {

  public static void main(String[] args) {
    if (Boolean.compare(true, false) == 0) {
      throw new RuntimeException();
    }
  }
}
