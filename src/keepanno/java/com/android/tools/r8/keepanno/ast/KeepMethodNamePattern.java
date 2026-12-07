// Copyright (c) 2022, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.ast;

import java.util.Objects;

public class KeepMethodNamePattern {

  private static final String INIT_STRING = "<init>";
  private static final String CLINIT_STRING = "<clinit>";
  private static final KeepMethodNamePattern ANY =
      new KeepMethodNamePattern(KeepStringPattern.any(), true);
  private static final KeepMethodNamePattern ANY_NON_INITIALIZER =
      new KeepMethodNamePattern(KeepStringPattern.any(), false);
  private static final KeepMethodNamePattern INSTANCE_INIT =
      new KeepMethodNamePattern(KeepStringPattern.exact(INIT_STRING), true);
  private static final KeepMethodNamePattern CLASS_INIT =
      new KeepMethodNamePattern(KeepStringPattern.exact(CLINIT_STRING), true);

  public static KeepMethodNamePattern any() {
    return KeepMethodNamePattern.ANY;
  }

  public static KeepMethodNamePattern anyNonInitializer() {
    return KeepMethodNamePattern.ANY_NON_INITIALIZER;
  }

  public static KeepMethodNamePattern instanceInitializer() {
    return KeepMethodNamePattern.INSTANCE_INIT;
  }

  public static KeepMethodNamePattern classInitializer() {
    return KeepMethodNamePattern.CLASS_INIT;
  }

  public static KeepMethodNamePattern exact(String methodName) {
    return fromStringPattern(KeepStringPattern.exact(methodName));
  }

  public static KeepMethodNamePattern fromStringPattern(KeepStringPattern pattern) {
    if (pattern.isAny()) {
      return KeepMethodNamePattern.ANY;
    }
    if (pattern.isExact()) {
      String exact = pattern.asExactString();
      if (INIT_STRING.equals(exact)) {
        return KeepMethodNamePattern.INSTANCE_INIT;
      }
      if (CLINIT_STRING.equals(exact)) {
        return KeepMethodNamePattern.CLASS_INIT;
      }
    }
    return new KeepMethodNamePattern(pattern, true);
  }

  private final KeepStringPattern pattern;
  private final boolean allowInitializers;

  private KeepMethodNamePattern(KeepStringPattern pattern, boolean allowInitializers) {
    assert pattern != null;
    this.pattern = pattern;
    this.allowInitializers = allowInitializers;
  }

  public KeepStringPattern asStringPattern() {
    return pattern;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof KeepMethodNamePattern)) {
      return false;
    }
    KeepMethodNamePattern that = (KeepMethodNamePattern) o;
    return allowInitializers == that.allowInitializers && pattern.equals(that.pattern);
  }

  @Override
  public int hashCode() {
    return Objects.hash(pattern, allowInitializers);
  }

  @Override
  public String toString() {
    return isAnyNonInitializer() ? "!initializer:*" : pattern.toString();
  }

  public boolean isAny() {
    return ANY == this;
  }

  public boolean isAnyNonInitializer() {
    return ANY_NON_INITIALIZER == this;
  }

  public boolean allowsInitializers() {
    return allowInitializers;
  }

  public boolean isClassInitializer() {
    return CLASS_INIT == this;
  }

  public boolean isInstanceInitializer() {
    return INSTANCE_INIT == this;
  }

  public boolean isExact() {
    return pattern.isExact();
  }

  public String asExactString() {
    return pattern.asExactString();
  }
}
