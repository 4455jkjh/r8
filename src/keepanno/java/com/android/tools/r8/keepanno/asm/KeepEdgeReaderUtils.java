// Copyright (c) 2022, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.keepanno.asm;

import static com.android.tools.r8.keepanno.utils.DescriptorUtils.toArrayDescriptor;

import com.android.tools.r8.keepanno.ast.KeepTypePattern;
import com.android.tools.r8.keepanno.ast.ParsingContext.PropertyParsingContext;
import java.util.function.Function;

/**
 * Utilities for mapping the syntax used in annotations to the keep-edge AST.
 *
 * <p>The AST explicitly avoids interpreting type strings as they are potentially ambiguous. These
 * utilities define the mappings from such syntax strings into the AST.
 */
public class KeepEdgeReaderUtils {

  public static String getBinaryNameFromClassTypeName(String classTypeName) {
    return classTypeName.replace('.', '/');
  }

  public static String getDescriptorFromClassTypeName(String classTypeName) {
    return getDescriptorFromBinaryName(getBinaryNameFromClassTypeName(classTypeName));
  }

  public static String getDescriptorFromBinaryName(String binaryName) {
    return "L" + binaryName + ";";
  }

  public static String getJavaTypeFromDescriptor(String descriptor) {
    if (descriptor.length() == 1) {
      switch (descriptor.charAt(0)) {
        case 'Z':
          return "boolean";
        case 'B':
          return "byte";
        case 'C':
          return "char";
        case 'S':
          return "short";
        case 'I':
          return "int";
        case 'J':
          return "long";
        case 'F':
          return "float";
        case 'D':
          return "double";
        case 'V':
          return "void";
        default:
          throw new IllegalStateException("Unexpected descriptor: " + descriptor);
      }
    }
    if (descriptor.charAt(0) == '[') {
      return getJavaTypeFromDescriptor(descriptor.substring(1)) + "[]";
    }
    if (descriptor.charAt(0) == 'L') {
      return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }
    throw new IllegalStateException("Unexpected descriptor: " + descriptor);
  }

  public static KeepTypePattern typePatternFromString(
      String string, PropertyParsingContext property) {
    return KeepTypePattern.fromDescriptor(internalDescriptorFromJavaType(string, property::error));
  }

  public static String getDescriptorFromJavaType(String type) {
    return internalDescriptorFromJavaType(type, IllegalStateException::new);
  }

  private static String internalDescriptorFromJavaType(
      String type, Function<String, RuntimeException> onError) {
    if (type.isEmpty()) {
      throw onError.apply("Invalid empty type");
    }
    int dimensions = 0;
    int end = type.length();
    while (end > 0 && type.charAt(end - 1) == ']') {
      if (end < 2 || type.charAt(end - 2) != '[') {
        throw onError.apply("Invalid type: '" + type + "'");
      }
      dimensions++;
      end -= 2;
    }
    if (end == 0) {
      throw onError.apply("Invalid type: '" + type + "'");
    }
    String baseType = dimensions == 0 ? type : type.substring(0, end);
    String baseDescriptor;
    switch (baseType) {
      case "boolean":
        baseDescriptor = "Z";
        break;
      case "byte":
        baseDescriptor = "B";
        break;
      case "char":
        baseDescriptor = "C";
        break;
      case "short":
        baseDescriptor = "S";
        break;
      case "int":
        baseDescriptor = "I";
        break;
      case "long":
        baseDescriptor = "J";
        break;
      case "float":
        baseDescriptor = "F";
        break;
      case "double":
        baseDescriptor = "D";
        break;
      case "void":
        if (dimensions > 0) {
          throw onError.apply("Invalid type: '" + type + "'");
        }
        return "V";
      default:
        baseDescriptor = getDescriptorFromClassTypeName(baseType);
        break;
    }
    if (dimensions == 0) {
      return baseDescriptor;
    }
    return toArrayDescriptor(dimensions, baseDescriptor);
  }
}
