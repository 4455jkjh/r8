// Copyright (c) 2020, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.ir.analysis.proto;

import com.android.tools.r8.graph.AppView;
import com.android.tools.r8.graph.DexEncodedField;
import com.android.tools.r8.graph.DexProgramClass;
import com.android.tools.r8.graph.DexType;
import com.android.tools.r8.ir.analysis.fieldvalueanalysis.StaticFieldValues;
import com.android.tools.r8.ir.analysis.fieldvalueanalysis.StaticFieldValues.EnumStaticFieldValues;
import com.android.tools.r8.ir.analysis.value.SingleNumberValue;
import com.android.tools.r8.ir.analysis.value.objectstate.ObjectState;
import com.android.tools.r8.shaking.AppInfoWithLiveness;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Proto enum switch maps can be removed even if the static enum fields are pinned. */
public class ProtoEnumSwitchMapRemover {

  private final ProtoReferences references;

  private final Set<DexType> protoEnums = new ReferenceOpenHashSet<>();
  private final Map<DexType, EnumStaticFieldValues> staticFieldValuesMap = new IdentityHashMap<>();
  private final Map<DexType, EnumStaticFieldValues> staticFieldValuesMapDelayed =
      new ConcurrentHashMap<>();

  public ProtoEnumSwitchMapRemover(ProtoReferences references) {
    this.references = references;
  }

  public void recordLiveProtoEnums(AppView<AppInfoWithLiveness> appView) {
    AppInfoWithLiveness appInfo = appView.appInfo();
    for (DexProgramClass clazz : appInfo.classes()) {
      if (clazz.isEnum()
          && appInfo.isLiveProgramClass(clazz)
          && clazz.getInterfaces().contains(references.enumLiteType)) {
        protoEnums.add(clazz.getType());
      }
    }
  }

  public void recordStaticValues(DexProgramClass clazz, StaticFieldValues staticFieldValues) {
    if (staticFieldValues == null || !staticFieldValues.isEnumStaticFieldValues()) {
      return;
    }
    assert clazz.isEnum();
    EnumStaticFieldValues enumStaticFieldValues = staticFieldValues.asEnumStaticFieldValues();
    if (isProtoEnum(clazz)) {
      staticFieldValuesMapDelayed.put(clazz.type, enumStaticFieldValues);
    }
  }

  public void updateVisibleStaticFieldValues() {
    staticFieldValuesMap.putAll(staticFieldValuesMapDelayed);
    staticFieldValuesMapDelayed.clear();
  }

  private boolean isProtoEnum(DexProgramClass clazz) {
    assert clazz.isEnum();
    return clazz.getType().isIdenticalTo(references.methodToInvokeType)
        || protoEnums.contains(clazz.getType());
  }

  public SingleNumberValue getOrdinal(
      DexProgramClass enumClass, DexEncodedField enumInstanceField, DexEncodedField ordinalField) {
    if (enumClass == null || ordinalField == null || !isProtoEnum(enumClass)) {
      return null;
    }
    EnumStaticFieldValues enumStaticFieldValues = staticFieldValuesMap.get(enumClass.type);
    if (enumStaticFieldValues == null) {
      // If the switch map is found in a wave previous to the wave containing the enum clinit,
      // then bail out. This can happen but is extremely uncommon.
      return null;
    }
    ObjectState state =
        enumStaticFieldValues.getObjectStateForPossiblyPinnedField(
            enumInstanceField.getReference());
    if (state == null) {
      return null;
    }
    return state.getAbstractFieldValue(ordinalField).asSingleNumberValue();
  }
}
