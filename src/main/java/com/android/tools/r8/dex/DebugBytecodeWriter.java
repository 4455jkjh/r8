// Copyright (c) 2016, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.dex;

import com.android.tools.r8.graph.DexString;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.ObjectToOffsetMapping;

public class DebugBytecodeWriter {

  private final ObjectToOffsetMapping mapping;
  private final DexOutputBuffer outputBuffer;

  public DebugBytecodeWriter(DexOutputBuffer outputBuffer, ObjectToOffsetMapping mapping) {
    this.mapping = mapping;
    this.outputBuffer = outputBuffer;
  }

  public void putByte(int item) {
    outputBuffer.putByte((byte) item);
  }

  public void putSleb128(int item) {
    outputBuffer.putSleb128(item);
  }

  public void putUleb128(int item) {
    outputBuffer.putUleb128(item);
  }

  private void putUleb128p1(int item) {
    putUleb128(item + 1);
  }

  private void putNoIndex() {
    putUleb128(0);
  }

  public void putType(DexType type) {
    if (type == null) {
      putNoIndex();
    } else {
      int index = mapping.getOffsetFor(type);
      putUleb128p1(index);
    }
  }

  public void putString(DexString string) {
    if (string == null) {
      putNoIndex();
    } else {
      int index = mapping.getOffsetFor(string);
      putUleb128p1(index);
    }
  }
}
