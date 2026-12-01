// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.ir.conversion;

import com.android.tools.r8.dex.code.DexInstruction;
import com.android.tools.r8.dex.code.DexSget;
import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexCode;
import com.android.tools.r8.graph.DexField;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.graph.ProgramMethod;
import com.android.tools.r8.shaking.assume.AssumeInfoCollection;

public class DexToDexCodeOptimizations {

  public static boolean shouldOptimize(AppView<?> appView, ProgramMethod method) {
    return shouldOptimize(appView, method.getDefinition().getCode().asDexCode());
  }

  public static boolean shouldOptimize(AppView<?> appView, DexCode code) {
    if (!appView.options().enableDexToDexCodeOptimizations) {
      return false;
    }
    AssumeInfoCollection assumeInfoCollection = appView.getAssumeInfoCollection();
    if (assumeInfoCollection.isEmpty()) {
      return false;
    }
    DexType androidOsBuildVersionType = appView.dexItemFactory().androidOsBuildVersionType;
    for (DexInstruction instruction : code.getInstructions()) {
      if (instruction instanceof DexSget) {
        DexField field = ((DexSget) instruction).getField();
        if (field.getHolderType().isIdenticalTo(androidOsBuildVersionType)
            && !assumeInfoCollection.getField(field).isEmpty()) {
          return true;
        }
      }
    }
    return false;
  }
}
