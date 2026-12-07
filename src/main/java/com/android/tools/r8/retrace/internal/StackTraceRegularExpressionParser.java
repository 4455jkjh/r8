// Copyright (c) 2019, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.retrace.internal;

import com.android.tools.r8.retrace.StackTraceLineParser;
import com.android.tools.r8.retrace.internal.StackTraceElementStringProxy.ClassNameType;
import com.android.tools.r8.retrace.internal.StackTraceElementStringProxy.StackTraceElementStringProxyBuilder;
import com.android.tools.r8.utils.internal.exceptions.Unreachable;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class StackTraceRegularExpressionParser
    implements StackTraceLineParser<String, StackTraceElementStringProxy> {

  // This is a slight modification of the default regular expression shown for proguard retrace
  // that allow for retracing classes in the form <class>: lorem ipsum...
  // Seems like Proguard retrace is expecting the form "Caused by: <class>".
  public static final String DEFAULT_REGULAR_EXPRESSION =
      "(?:.*?\\bat\\s+%c\\.%m\\s*\\(%S\\)\\p{Z}*(?:~\\[.*\\])?)"
          + "|(?:(?:(?:%c|.*)?[:\"]\\s+)?%c(?:(:|]).*)?)";

  private final Pattern compiledPattern;

  private static final int NO_MATCH = -1;

  private final SourceFileLineNumberGroup sourceFileLineNumberGroup =
      new SourceFileLineNumberGroup();
  private final List<RegularExpressionGroupHandler> handlers;
  private final TypeNameGroup typeNameGroup = new TypeNameGroup();
  private final BinaryNameGroup binaryNameGroup = new BinaryNameGroup();
  private final SourceFileGroup sourceFileGroup = new SourceFileGroup();
  private final LineNumberGroup lineNumberGroup = new LineNumberGroup();
  private final FieldOrReturnTypeGroup fieldOrReturnTypeGroup = new FieldOrReturnTypeGroup();
  private final MethodArgumentsGroup methodArgumentsGroup = new MethodArgumentsGroup();
  private final MethodNameGroup methodNameGroup = new MethodNameGroup();
  private final FieldNameGroup fieldNameGroup = new FieldNameGroup();

  private static final String CAPTURE_GROUP_PREFIX = "captureGroup";
  private static final int FIRST_CAPTURE_GROUP_INDEX = 0;

  public StackTraceRegularExpressionParser() {
    this(DEFAULT_REGULAR_EXPRESSION);
  }

  public StackTraceRegularExpressionParser(String regularExpression) {
    handlers = new ArrayList<>();
    StringBuilder refinedRegularExpressionBuilder = new StringBuilder();
    registerGroups(
        regularExpression, refinedRegularExpressionBuilder, handlers, FIRST_CAPTURE_GROUP_INDEX);
    compiledPattern = Pattern.compile(refinedRegularExpressionBuilder.toString());
  }

  @Override
  public StackTraceElementStringProxy parse(String stackTraceLine) {
    StackTraceElementStringProxyBuilder proxyBuilder =
        StackTraceElementStringProxy.builder(stackTraceLine);
    Matcher matcher = compiledPattern.matcher(stackTraceLine);
    if (matcher.matches()) {
      boolean seenMatchedClassHandler = false;
      for (RegularExpressionGroupHandler handler : handlers) {
        if (seenMatchedClassHandler && handler.isClassHandler()) {
          continue;
        }
        if (handler.matchHandler(proxyBuilder, matcher)) {
          seenMatchedClassHandler |= handler.isClassHandler();
        }
      }
    }
    return proxyBuilder.build();
  }

  @SuppressWarnings("UnnecessaryParentheses")
  private int registerGroups(
      String regularExpression,
      StringBuilder refinedRegularExpression,
      List<RegularExpressionGroupHandler> handlers,
      int captureGroupIndex) {
    int lastCommittedIndex = 0;
    boolean seenPercentage = false;
    boolean escaped = false;
    for (int i = 0; i < regularExpression.length(); i++) {
      if (seenPercentage) {
        assert !escaped;
        final RegularExpressionGroup group = getGroupFromVariable(regularExpression.charAt(i));
        refinedRegularExpression.append(regularExpression, lastCommittedIndex, i - 1);
        if (group.isSynthetic()) {
          captureGroupIndex =
              registerGroups(
                  group.subExpression(), refinedRegularExpression, handlers, captureGroupIndex);
        } else {
          String captureGroupName = CAPTURE_GROUP_PREFIX + (captureGroupIndex++);
          refinedRegularExpression
              .append("(?<")
              .append(captureGroupName)
              .append(">")
              .append(group.subExpression())
              .append(")");
          handlers.add(group.createHandler(captureGroupName));
        }
        lastCommittedIndex = i + 1;
        seenPercentage = false;
      } else {
        seenPercentage = !escaped && regularExpression.charAt(i) == '%';
        escaped = !escaped && regularExpression.charAt(i) == '\\';
      }
    }
    refinedRegularExpression.append(
        regularExpression, lastCommittedIndex, regularExpression.length());
    return captureGroupIndex;
  }

  private RegularExpressionGroup getGroupFromVariable(char variable) {
    switch (variable) {
      case 'c':
        return typeNameGroup;
      case 'C':
        return binaryNameGroup;
      case 'm':
        return methodNameGroup;
      case 'f':
        return fieldNameGroup;
      case 's':
        return sourceFileGroup;
      case 'l':
        return lineNumberGroup;
      case 'S':
        return sourceFileLineNumberGroup;
      case 't':
        return fieldOrReturnTypeGroup;
      case 'a':
        return methodArgumentsGroup;
      default:
        throw new Unreachable("Unexpected variable: " + variable);
    }
  }

  interface RegularExpressionGroupHandler {

    boolean matchHandler(StackTraceElementStringProxyBuilder builder, Matcher matcher);

    default boolean isClassHandler() {
      return false;
    }
  }

  abstract static class RegularExpressionGroup {

    abstract String subExpression();

    abstract RegularExpressionGroupHandler createHandler(String captureGroup);

    boolean isSynthetic() {
      return false;
    }
  }

  private static final String notAllowedCharactersInClassLoaderOrModule = "\\s\\[\\];:()<>";
  private static final String notAllowedCharacters =
      notAllowedCharactersInClassLoaderOrModule + "./";
  private static final String notAllowedCharactersInMethodArgument = notAllowedCharacters + ",";
  private static final String identifierPrefix = "[^\\d" + notAllowedCharacters + "]";
  private static final String identifierSuffix = "[^" + notAllowedCharacters + "]*";
  private static final String identifierSegment = identifierPrefix + identifierSuffix;
  private static final String subsequentIdentifierSegment = "[^" + notAllowedCharacters + "]+";
  private static final String subsequentIdentifierSegmentPossessive =
      "[^" + notAllowedCharacters + "]++";
  // Quantifying atomic groups directly as (?>...)* compiles to Pattern$Curly rather than a
  // recursive Pattern$Loop, greatly reducing Java stack frames per segment even though the inner
  // segment expressions are already possessive.
  private static final String dotSeparatedSubsequentIdentifier =
      "(?>" + subsequentIdentifierSegmentPossessive + "\\.)*" + subsequentIdentifierSegment;
  private static final String dotSeparatedIdentifier =
      identifierSegment + "(?:\\." + dotSeparatedSubsequentIdentifier + ")?";
  private static final String methodArgumentIdentifierPrefix =
      "[^\\d" + notAllowedCharactersInMethodArgument + "]";
  private static final String methodArgumentIdentifierSuffix =
      "[^" + notAllowedCharactersInMethodArgument + "]*";
  private static final String methodArgumentIdentifierSuffixPossessive =
      "[^" + notAllowedCharactersInMethodArgument + "]*+";
  private static final String methodArgumentIdentifierSegment =
      methodArgumentIdentifierPrefix + methodArgumentIdentifierSuffix;
  private static final String methodArgumentIdentifierSegmentPossessive =
      methodArgumentIdentifierPrefix + methodArgumentIdentifierSuffixPossessive;
  private static final String methodArgumentSubsequentIdentifierSegment =
      "[^" + notAllowedCharactersInMethodArgument + "]+";
  private static final String methodArgumentSubsequentIdentifierSegmentPossessive =
      "[^" + notAllowedCharactersInMethodArgument + "]++";
  private static final String classLoaderOrModuleNonSlashChar =
      "[^" + notAllowedCharactersInClassLoaderOrModule + "/]";
  // StackTraceElement prefixes at most two '/'-delimited segments: [<loader>/][<module>[@<ver>]/].
  private static final String firstClassLoaderOrModuleSegment =
      "(?:[^\\d"
          + notAllowedCharactersInClassLoaderOrModule
          + "/]"
          + classLoaderOrModuleNonSlashChar
          + "*+)?+/";
  private static final String optionalSecondClassLoaderOrModuleSegment =
      "(?:" + classLoaderOrModuleNonSlashChar + "*+/)?";
  private static final String classLoaderOrModulePrefix =
      firstClassLoaderOrModuleSegment + optionalSecondClassLoaderOrModuleSegment;

  private static final String METHOD_NAME_REGULAR_EXPRESSION =
      "(?:" + identifierSegment + "|\\<init\\>|\\<clinit\\>)";

  abstract static class ClassNameGroup extends RegularExpressionGroup {

    abstract ClassNameType getClassNameType();

    @Override
    RegularExpressionGroupHandler createHandler(String captureGroup) {
      return new RegularExpressionGroupHandler() {
        @Override
        public boolean matchHandler(StackTraceElementStringProxyBuilder builder, Matcher matcher) {
          int startOfGroup = matcher.start(captureGroup);
          if (startOfGroup == NO_MATCH) {
            return false;
          }
          String typeName = matcher.group(captureGroup);
          if (typeName.equals("Suppressed")) {
            // Ensure we do not map suppressed.
            return false;
          }
          // Printing stack traces on the jvm can include classloader and/or module + version.
          // These are separated by a '/', so if one is present always take the last entry since
          // this contains the class name.
          if (getClassNameType().isTypeName()) {
            startOfGroup += typeName.lastIndexOf('/') + 1;
          }
          builder.registerClassName(startOfGroup, matcher.end(captureGroup), getClassNameType());
          return true;
        }

        @Override
        public boolean isClassHandler() {
          return true;
        }
      };
    }
  }

  private static class TypeNameGroup extends ClassNameGroup {

    @Override
    String subExpression() {
      return "(?:"
          + classLoaderOrModulePrefix
          + dotSeparatedSubsequentIdentifier
          + "|"
          + dotSeparatedIdentifier
          + ")";
    }

    @Override
    ClassNameType getClassNameType() {
      return ClassNameType.TYPENAME;
    }
  }

  private static class BinaryNameGroup extends ClassNameGroup {

    @Override
    String subExpression() {
      // Quantify (?>...)* directly to compile to Pattern$Curly and shrink Pattern stack frames.
      return identifierSegment
          + "(?:\\/(?>"
          + subsequentIdentifierSegmentPossessive
          + "\\/)*"
          + subsequentIdentifierSegment
          + ")?";
    }

    @Override
    ClassNameType getClassNameType() {
      return ClassNameType.BINARY;
    }
  }

  private static class MethodNameGroup extends RegularExpressionGroup {

    @Override
    String subExpression() {
      return METHOD_NAME_REGULAR_EXPRESSION;
    }

    @Override
    RegularExpressionGroupHandler createHandler(String captureGroup) {
      return (builder, matcher) -> {
        int startOfGroup = matcher.start(captureGroup);
        if (startOfGroup == NO_MATCH) {
          return false;
        }
        builder.registerMethodName(startOfGroup, matcher.end(captureGroup));
        return true;
      };
    }
  }

  private static class FieldNameGroup extends RegularExpressionGroup {

    @Override
    String subExpression() {
      return identifierSegment;
    }

    @Override
    RegularExpressionGroupHandler createHandler(String captureGroup) {
      return (builder, matcher) -> {
        int startOfGroup = matcher.start(captureGroup);
        if (startOfGroup == NO_MATCH) {
          return false;
        }
        builder.registerFieldName(startOfGroup, matcher.end(captureGroup));
        return true;
      };
    }
  }

  private static class SourceFileGroup extends RegularExpressionGroup {

    @Override
    String subExpression() {
      String anyNonDigitNonColonCharNonWhiteSpace = "[^\\d:\\s]";
      String anyNonColonChar = "[^:]";
      String colonsWithNonDigitOrWhiteSpaceSuffix = ":++" + anyNonDigitNonColonCharNonWhiteSpace;
      // Quantify (?>...)* directly with a possessive inner '*' to compile to Pattern$Curly and
      // shrink stack frames; the trailing non-possessive optional group preserves backtracking over
      // trailing delimiters (e.g., ')').
      return anyNonColonChar
          + "*(?>"
          + colonsWithNonDigitOrWhiteSpaceSuffix
          + anyNonColonChar
          + "*+)*(?:"
          + colonsWithNonDigitOrWhiteSpaceSuffix
          + anyNonColonChar
          + "*)?";
    }

    @Override
    RegularExpressionGroupHandler createHandler(String captureGroup) {
      return (builder, matcher) -> {
        int startOfGroup = matcher.start(captureGroup);
        if (startOfGroup == NO_MATCH) {
          return false;
        }
        builder.registerSourceFile(startOfGroup, matcher.end(captureGroup));
        return true;
      };
    }
  }

  private static class LineNumberGroup extends RegularExpressionGroup {

    @Override
    String subExpression() {
      return "\\d*";
    }

    @Override
    RegularExpressionGroupHandler createHandler(String captureGroup) {
      return (builder, matcher) -> {
        int startOfGroup = matcher.start(captureGroup);
        if (startOfGroup == NO_MATCH) {
          return false;
        }
        boolean insertSeparatorForRetraced = false;
        // We need to include ':' in the group since we may want to rewrite '(SourceFile:0)` into
        // (SourceFile) and not (SourceFile:)
        if (startOfGroup > 0 && builder.getLine().charAt(startOfGroup - 1) == ':') {
          startOfGroup = startOfGroup - 1;
          insertSeparatorForRetraced = true;
        }
        int end = matcher.end(captureGroup);
        builder.registerLineNumber(startOfGroup, end, insertSeparatorForRetraced);
        return true;
      };
    }
  }

  private static class SourceFileLineNumberGroup extends RegularExpressionGroup {

    @Override
    String subExpression() {
      return ".*";
    }

    @Override
    RegularExpressionGroupHandler createHandler(String captureGroup) {
      return (builder, matcher) -> {
        int startOfGroup = matcher.start(captureGroup);
        if (startOfGroup == NO_MATCH) {
          return false;
        }
        int endOfSourceFileInGroup = findEndOfSourceFile(matcher.group(captureGroup));
        int sourceFileEnd = startOfGroup + endOfSourceFileInGroup;
        builder.registerSourceFile(startOfGroup, sourceFileEnd);
        int endOfMatch = matcher.end(captureGroup);
        // We need to include ':' in the group since we may want to rewrite '(SourceFile:0)` into
        // (SourceFile) and not (SourceFile:). We fix this by setting the start of the linenumber
        // group to the end of the SourceFile group and then force inserting ':'.
        builder.registerLineNumber(Integer.min(sourceFileEnd, endOfMatch), endOfMatch, true);
        return true;
      };
    }

    private int findEndOfSourceFile(String group) {
      int index = group.length();
      while (index > 0) {
        char currentChar = group.charAt(index - 1);
        if (currentChar == ':' && index < group.length()) {
          // Subtract the ':' from the length.
          return index - 1;
        }
        if (!Character.isDigit(currentChar)) {
          return group.length();
        }
        index--;
      }
      return group.length();
    }
  }

  private static final String JAVA_TYPE_REGULAR_EXPRESSION = dotSeparatedIdentifier + "[\\[\\]]*";

  // Quantify (?>...)* directly to compile to Pattern$Curly and shrink Pattern stack frames.
  private static final String METHOD_ARGUMENT_TYPE_REGULAR_EXPRESSION =
      methodArgumentIdentifierSegment
          + "(?:\\.(?>"
          + methodArgumentSubsequentIdentifierSegmentPossessive
          + "\\.)*"
          + methodArgumentSubsequentIdentifierSegment
          + ")?[\\[\\]]*";

  private static final String METHOD_ARGUMENT_TYPE_REGULAR_EXPRESSION_POSSESSIVE =
      methodArgumentIdentifierSegmentPossessive
          + "(?:\\."
          + methodArgumentSubsequentIdentifierSegmentPossessive
          + ")*+[\\[\\]]*+";

  private static class FieldOrReturnTypeGroup extends RegularExpressionGroup {

    @Override
    String subExpression() {
      return JAVA_TYPE_REGULAR_EXPRESSION;
    }

    @Override
    RegularExpressionGroupHandler createHandler(String captureGroup) {
      return (builder, matcher) -> {
        int startOfGroup = matcher.start(captureGroup);
        if (startOfGroup == NO_MATCH) {
          return false;
        }
        builder.registerFieldOrReturnType(startOfGroup, matcher.end(captureGroup));
        return true;
      };
    }
  }

  private static class MethodArgumentsGroup extends RegularExpressionGroup {

    @Override
    String subExpression() {
      // Keep the outer '*' non-possessive so custom regexes with a ',' delimiter after %a can
      // backtrack, while quantifying (?>...)* directly to compile to Pattern$Curly.
      return "(?:(?>"
          + METHOD_ARGUMENT_TYPE_REGULAR_EXPRESSION_POSSESSIVE
          + "\\,\\s*+)*"
          + METHOD_ARGUMENT_TYPE_REGULAR_EXPRESSION
          + ")?";
    }

    @Override
    RegularExpressionGroupHandler createHandler(String captureGroup) {
      return (builder, matcher) -> {
        int startOfGroup = matcher.start(captureGroup);
        if (startOfGroup == NO_MATCH) {
          return false;
        }
        builder.registerMethodArguments(startOfGroup, matcher.end(captureGroup));
        return true;
      };
    }
  }
}
