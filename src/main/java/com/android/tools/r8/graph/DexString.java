// Copyright (c) 2016, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.graph;

import com.android.tools.r8.dex.IndexedItemCollection;
import com.android.tools.r8.lightir.LirConstant;
import com.android.tools.r8.utils.AndroidApiLevel;
import com.android.tools.r8.utils.DescriptorUtils;
import com.android.tools.r8.utils.IdentifierUtils;
import com.android.tools.r8.utils.internal.StringUtils;
import com.android.tools.r8.utils.internal.ThrowingCharIterator;
import com.android.tools.r8.utils.internal.exceptions.Unreachable;
import com.android.tools.r8.utils.structural.CompareToVisitor;
import com.android.tools.r8.utils.structural.HashingVisitor;
import com.android.tools.r8.utils.structural.StructuralMapping;
import java.io.UTFDataFormatException;
import java.util.Arrays;
import java.util.NoSuchElementException;

public class DexString extends IndexedDexItem
    implements NamingLensComparable<DexString>, LirConstant {

  @SuppressWarnings("ReferenceEquality")
  public static boolean identical(DexString t1, DexString t2) {
    return t1 == t2;
  }

  public final boolean isIdenticalTo(DexString other) {
    return identical(this, other);
  }

  public final boolean isNotIdenticalTo(DexString other) {
    return !isIdenticalTo(other);
  }

  public static final DexString[] EMPTY_ARRAY = {};
  public static final int NON_ASCII_MUTF8_HASH = -1;
  private static final int ARRAY_CHARACTER = '[';

  private final int javaLangStringLength; // size of this string, in UTF-16
  public final byte[] content;

  DexString(int javaLangStringLength, byte[] content) {
    this.javaLangStringLength = javaLangStringLength;
    this.content = content;
  }

  DexString(String string) {
    this.javaLangStringLength = string.length();
    this.content = encodeToMutf8(string);
  }

  public char charAt(int index) {
    if (index < 0 || index >= javaLangStringLength) {
      throw new StringIndexOutOfBoundsException(index);
    }
    try {
      ThrowingCharIterator<UTFDataFormatException> iterator = iterator();
      for (int i = 0; i < index; i++) {
        iterator.nextChar();
      }
      return iterator.nextChar();
    } catch (UTFDataFormatException e) {
      throw new RuntimeException("Bad format", e);
    }
  }

  public boolean equalsIgnoreCase(DexString str) {
    return toString().equalsIgnoreCase(str.toString());
  }

  public char getFirstByteAsChar() {
    return (char) content[0];
  }

  public int indexOf(int ch) {
    return toString().indexOf(ch);
  }

  public int indexOf(int ch, int fromIndex) {
    return toString().indexOf(ch, fromIndex);
  }

  public int indexOf(DexString str) {
    return toString().indexOf(str.toString());
  }

  public int indexOf(DexString str, int fromIndex) {
    return toString().indexOf(str.toString(), fromIndex);
  }

  public boolean isEmpty() {
    return javaLangStringLength == 0;
  }

  public boolean isEqualTo(String string) {
    if (javaLangStringLength != string.length()) {
      return false;
    }
    int index = 0;
    ThrowingCharIterator<UTFDataFormatException> iterator = iterator();
    while (iterator.hasNext()) {
      int c;
      try {
        c = iterator.nextChar();
      } catch (UTFDataFormatException e) {
        return false;
      }
      if (c != string.charAt(index)) {
        return false;
      }
      index++;
    }
    assert index == javaLangStringLength;
    return true;
  }

  /**
   * Checks whether this {@link DexString} is equal to {@code string}, assuming {@code string}
   * contains only non-NUL ASCII characters ({@code 0x01..0x7f}).
   */
  public boolean isEqualToAscii(String string) {
    assert verifyIsAscii(string);
    int length = string.length();
    if (content.length != length + 1 || content[length] != 0) {
      return false;
    }
    for (int i = 0; i < length; i++) {
      if ((content[i] & 0xff) != string.charAt(i)) {
        return false;
      }
    }
    return true;
  }

  public int lastIndexOf(int ch) {
    return toString().lastIndexOf(ch);
  }

  public int lastIndexOf(int ch, int fromIndex) {
    return toString().lastIndexOf(ch, fromIndex);
  }

  public int lastIndexOf(DexString str) {
    return toString().lastIndexOf(str.toString());
  }

  public int lastIndexOf(DexString str, int fromIndex) {
    return toString().lastIndexOf(str.toString(), fromIndex);
  }

  public int length() {
    return javaLangStringLength;
  }

  public DexString substring(int beginIndex, DexItemFactory factory) {
    String str = toString();
    String substring = str.substring(beginIndex);
    return substring.equals(str) ? this : factory.createString(substring);
  }

  @SuppressWarnings("InconsistentOverloads")
  public DexString substring(int beginIndex, int endIndex, DexItemFactory factory) {
    String str = toString();
    String substring = str.substring(beginIndex, endIndex);
    return substring.equals(str) ? this : factory.createString(substring);
  }

  public DexString trim(DexItemFactory factory) {
    String str = toString();
    String trimmed = str.trim();
    return trimmed.equals(str) ? this : factory.createString(trimmed);
  }

  @Override
  public DexString self() {
    return this;
  }

  @Override
  public StructuralMapping<DexString> getStructuralMapping() {
    // Structural accept is never accessed as all accept methods are defined directly.
    throw new Unreachable();
  }

  public byte byteAt(int index) {
    return content[index];
  }

  /** DexString is a leaf item so we directly define its compareTo which avoids overhead. */
  @Override
  public int compareTo(DexString other) {
    return internalCompareTo(other);
  }

  public int javaLangStringCompareTo(DexString other) {
    return toString().compareTo(other.toString());
  }

  public int javaLangStringHashCode() {
    return toString().hashCode();
  }

  public int compareToIgnoreCase(DexString other) {
    return toString().compareToIgnoreCase(other.toString());
  }

  @Override
  public int acceptCompareTo(DexString other, CompareToVisitor visitor) {
    return visitor.visitDexString(this, other);
  }

  @Override
  public void acceptHashing(HashingVisitor visitor) {
    visitor.visitDexString(this);
  }

  @Override
  public LirConstantOrder getLirConstantOrder() {
    return LirConstantOrder.STRING;
  }

  @Override
  public int internalLirConstantAcceptCompareTo(LirConstant other, CompareToVisitor visitor) {
    return acceptCompareTo((DexString) other, visitor);
  }

  @Override
  public void internalLirConstantAcceptHashing(HashingVisitor visitor) {
    visitor.visitDexString(this);
  }

  public ThrowingCharIterator<UTFDataFormatException> iterator() {
    return iterator(0);
  }

  public ThrowingCharIterator<UTFDataFormatException> iterator(int startIndex) {
    return new ThrowingCharIterator<UTFDataFormatException>() {

      private int i = startIndex;

      @Override
      public char nextChar() throws UTFDataFormatException {
        if (!hasNext()) {
          throw new NoSuchElementException();
        }
        char a = (char) (content[i++] & 0xff);
        assert a != 0;
        if (a < '\u0080') {
          return a;
        }
        if ((a & 0xe0) == 0xc0) {
          int b = content[i++] & 0xff;
          if ((b & 0xC0) == 0x80) {
            return (char) (((a & 0x1F) << 6) | (b & 0x3F));
          }
          throw badSecondByteException(a, b);
        }
        if ((a & 0xf0) == 0xe0) {
          int b = content[i++] & 0xff;
          int c = content[i++] & 0xff;
          if ((b & 0xC0) == 0x80 && (c & 0xC0) == 0x80) {
            return (char) (((a & 0x0F) << 12) | ((b & 0x3F) << 6) | (c & 0x3F));
          }
          throw badSecondOrThirdByteException(a, b, c);
        }
        throw badByteException(a);
      }

      @Override
      public boolean hasNext() {
        return i < content.length && (content[i] & 0xff) != 0;
      }
    };
  }

  @Override
  public final int hashCode() {
    return System.identityHashCode(this);
  }

  @Override
  public final boolean equals(Object other) {
    return this == other;
  }

  @Override
  public String toString() {
    try {
      return decode();
    } catch (UTFDataFormatException e) {
      throw new RuntimeException("Bad format", e);
    }
  }

  public String toASCIIString() {
    try {
      return StringUtils.toASCIIString(decode());
    } catch (UTFDataFormatException e) {
      throw new RuntimeException("Bad format", e);
    }
  }

  private String decode() throws UTFDataFormatException {
    return decodeFromMutf8(content, javaLangStringLength);
  }

  public int decodePrefix(char[] out) throws UTFDataFormatException {
    return decodePrefixFromMutf8(content, out);
  }

  public static String decodeFromMutf8(byte[] content, int javaLangStringLength)
      throws UTFDataFormatException {
    char[] out = new char[javaLangStringLength];
    int decodedLength = decodePrefixFromMutf8(content, out);
    return new String(out, 0, decodedLength);
  }

  // Inspired from /dex/src/main/java/com/android/dex/Mutf8.java
  public static int decodePrefixFromMutf8(byte[] content, char[] out)
      throws UTFDataFormatException {
    int s = 0;
    int p = 0;
    int prefixLength = out.length;
    while (true) {
      char a = (char) (content[p++] & 0xff);
      if (a == 0) {
        return s;
      }
      out[s] = a;
      if (a < '\u0080') {
        if (++s == prefixLength) {
          return s;
        }
      } else if ((a & 0xe0) == 0xc0) {
        int b = content[p++] & 0xff;
        if ((b & 0xC0) != 0x80) {
          throw badSecondByteException(a, b);
        }
        out[s] = (char) (((a & 0x1F) << 6) | (b & 0x3F));
        if (++s == prefixLength) {
          return s;
        }
      } else if ((a & 0xf0) == 0xe0) {
        int b = content[p++] & 0xff;
        int c = content[p++] & 0xff;
        if (((b & 0xC0) != 0x80) || ((c & 0xC0) != 0x80)) {
          throw badSecondOrThirdByteException(a, b, c);
        }
        out[s] = (char) (((a & 0x0F) << 12) | ((b & 0x3F) << 6) | (c & 0x3F));
        if (++s == prefixLength) {
          return s;
        }
      } else {
        throw badByteException(a);
      }
    }
  }

  public int decodedHashCode() throws UTFDataFormatException {
    if (javaLangStringLength == 0) {
      assert decode().hashCode() == 0;
      return 0;
    }
    int h = 0;
    int p = 0;
    while (true) {
      char a = (char) (content[p++] & 0xff);
      if (a == 0) {
        break;
      }
      if (a < '\u0080') {
        h = 31 * h + a;
      } else if ((a & 0xe0) == 0xc0) {
        int b = content[p++] & 0xff;
        if ((b & 0xC0) != 0x80) {
          throw badSecondByteException(a, b);
        }
        h = 31 * h + (char) (((a & 0x1F) << 6) | (b & 0x3F));
      } else if ((a & 0xf0) == 0xe0) {
        int b = content[p++] & 0xff;
        int c = content[p++] & 0xff;
        if (((b & 0xC0) != 0x80) || ((c & 0xC0) != 0x80)) {
          throw badSecondOrThirdByteException(a, b, c);
        }
        h = 31 * h + (char) (((a & 0x0F) << 12) | ((b & 0x3F) << 6) | (c & 0x3F));
      } else {
        throw badByteException(a);
      }
    }

    assert h == decode().hashCode();
    return h;
  }

  private static UTFDataFormatException badByteException(int a) {
    return new UTFDataFormatException("bad byte: " + Integer.toHexString((char) (a & 0xff)) + ")");
  }

  private static UTFDataFormatException badSecondByteException(int a, int b) {
    return new UTFDataFormatException(
        "bad second byte (first: "
            + Integer.toHexString((char) (a & 0xff))
            + ", second: "
            + Integer.toHexString((char) (b & 0xff))
            + ")");
  }

  private static UTFDataFormatException badSecondOrThirdByteException(int a, int b, int c) {
    return new UTFDataFormatException(
        "bad second or third byte (first: "
            + Integer.toHexString((char) (a & 0xff))
            + ", second: "
            + Integer.toHexString((char) (b & 0xff))
            + ", third: "
            + Integer.toHexString((char) (c & 0xff))
            + ")");
  }

  // Inspired from /dex/src/main/java/com/android/dex/Mutf8.java
  private static int countBytes(String string) {
    // We need an extra byte for the terminating '0'.
    int result = 1;
    for (int i = 0; i < string.length(); ++i) {
      result += countBytes(string.charAt(i));
      assert result > 0;
    }
    return result;
  }

  public static int countBytes(char ch) {
    if (ch != 0 && ch <= 127) { // U+0000 uses two bytes.
      return 1;
    }
    if (ch <= 2047) {
      return 2;
    }
    return 3;
  }

  // Inspired from /dex/src/main/java/com/android/dex/Mutf8.java
  public static byte[] encodeToMutf8(String string) {
    byte[] result = new byte[countBytes(string)];
    int offset = 0;
    for (int i = 0; i < string.length(); i++) {
      offset = encodeToMutf8(string.charAt(i), result, offset);
    }
    result[offset] = 0;
    return result;
  }

  public static int encodeToMutf8(char ch, byte[] array, int offset) {
    if (ch != 0 && ch <= 127) { // U+0000 uses two bytes.
      array[offset++] = (byte) ch;
    } else if (ch <= 2047) {
      array[offset++] = (byte) (0xc0 | (0x1f & (ch >> 6)));
      array[offset++] = (byte) (0x80 | (0x3f & ch));
    } else {
      array[offset++] = (byte) (0xe0 | (0x0f & (ch >> 12)));
      array[offset++] = (byte) (0x80 | (0x3f & (ch >> 6)));
      array[offset++] = (byte) (0x80 | (0x3f & ch));
    }
    return offset;
  }

  /**
   * Computes {@code Arrays.hashCode(encodeToMutf8(string))} without allocating a {@code byte[]} if
   * {@code string} contains only non-NUL ASCII characters ({@code 0x01..0x7f}).
   *
   * <p>Returns {@link #NON_ASCII_MUTF8_HASH} ({@code -1}) if {@code string} contains NUL or any
   * non-ASCII character, or if the computed 32-bit hash itself equals {@code -1} (in which case
   * callers fall back to full MUTF-8 encoding with the same {@code -1} hash).
   */
  public static int tryComputeAsciiMutf8Hash(String string) {
    int h = 1;
    int length = string.length();
    for (int i = 0; i < length; i++) {
      char ch = string.charAt(i);
      if (ch == 0 || ch > 0x7f) {
        return NON_ASCII_MUTF8_HASH;
      }
      h = 31 * h + ch;
    }
    // Account for the trailing 0 terminator in MUTF-8.
    return 31 * h;
  }

  /**
   * Encodes {@code string} to MUTF-8 assuming it contains only non-NUL ASCII characters ({@code
   * 0x01..0x7f}).
   */
  public static byte[] encodeAsciiToMutf8(String string) {
    assert verifyIsAscii(string);
    int length = string.length();
    byte[] result = new byte[length + 1];
    for (int i = 0; i < length; i++) {
      result[i] = (byte) string.charAt(i);
    }
    return result;
  }

  private static boolean verifyIsAscii(String string) {
    for (int i = 0; i < string.length(); i++) {
      char ch = string.charAt(i);
      assert ch != 0;
      assert ch <= 0x7f;
    }
    return true;
  }

  @Override
  public void collectIndexedItems(AppView<?> appView, IndexedItemCollection indexedItems) {
    collectIndexedItems(indexedItems);
  }

  public void collectIndexedItems(IndexedItemCollection indexedItems) {
    indexedItems.addString(this);
  }

  @Override
  public int getOffset(ObjectToOffsetMapping mapping) {
    return mapping.getOffsetFor(this);
  }

  private int internalCompareTo(DexString other) {
    // Compare the bytes, as comparing UTF-8 encoded strings as strings of unsigned bytes gives
    // the same result as comparing the corresponding Unicode strings lexicographically by
    // codepoint. The only complication is the MUTF-8 encoding have the two byte encoding c0 80 of
    // the null character (U+0000) to allow embedded null characters.
    // Supplementary characters (unicode code points above U+FFFF) are always represented as
    // surrogate pairs and are compared using UTF-16 code units as per Java string semantics.
    // Both arrays are NUL-terminated with no interior 0 byte, so when one string is a prefix of
    // the other, Arrays.mismatch stops at the shorter string's trailing 0 (in bounds for both).
    byte[] otherContent = other.content;
    assert content[content.length - 1] == 0 && otherContent[otherContent.length - 1] == 0;
    int index = Arrays.mismatch(content, otherContent);
    if (index == -1) {
      return 0;
    }
    int b1 = content[index] & 0xff;
    int b2 = otherContent[index] & 0xff;
    // If either string has the embedded null character (0xc0 0x80) starting here and the other has
    // not ended (0x00), the null character sorts lowest. Since b1 != b2, at most one side matches.
    if (b1 == 0xc0 && b2 != 0 && (content[index + 1] & 0xff) == 0x80) {
      return -1;
    }
    if (b2 == 0xc0 && b1 != 0 && (otherContent[index + 1] & 0xff) == 0x80) {
      return 1;
    }
    return b1 - b2;
  }

  private static boolean isRelaxedDexIdentifierAsciiByte(byte b) {
    assert b > 0;
    boolean result =
        (b >= 'a' && b <= 'z')
            || (b >= 'A' && b <= 'Z')
            || (b >= '0' && b <= '9')
            || b == '$'
            || b == '-'
            || b == '_'
            || b == ' ';
    assert result == IdentifierUtils.isRelaxedDexIdentifierPart(b);
    return result;
  }

  public boolean isValidMethodName() {
    int len = content.length - 1;
    if (len <= 0) {
      return false;
    }
    if (len != javaLangStringLength || content[len] != 0) {
      return isValidMethodNameSlow();
    }
    if (content[0] == '<') {
      if (len == 6
          && content[1] == 'i'
          && content[2] == 'n'
          && content[3] == 'i'
          && content[4] == 't'
          && content[5] == '>') {
        return true;
      }
      if (len == 8
          && content[1] == 'c'
          && content[2] == 'l'
          && content[3] == 'i'
          && content[4] == 'n'
          && content[5] == 'i'
          && content[6] == 't'
          && content[7] == '>') {
        return true;
      }
      return false;
    }
    for (int i = 0; i < len; i++) {
      byte b = content[i];
      if (b <= 0) {
        return isValidMethodNameSlow();
      }
      if (!isRelaxedDexIdentifierAsciiByte(b)) {
        return false;
      }
    }
    return true;
  }

  private boolean isValidMethodNameSlow() {
    try {
      return DescriptorUtils.isValidMethodName(decode());
    } catch (UTFDataFormatException e) {
      return false;
    }
  }

  public boolean isValidFieldName() {
    int len = content.length - 1;
    if (len <= 0) {
      return false;
    }
    if (len != javaLangStringLength || content[len] != 0 || content[0] == '<') {
      return isValidFieldNameSlow();
    }
    for (int i = 0; i < len; i++) {
      byte b = content[i];
      if (b <= 0) {
        return isValidFieldNameSlow();
      }
      if (!isRelaxedDexIdentifierAsciiByte(b)) {
        return false;
      }
    }
    return true;
  }

  private boolean isValidFieldNameSlow() {
    try {
      return DescriptorUtils.isValidFieldName(decode());
    } catch (UTFDataFormatException e) {
      return false;
    }
  }

  public boolean isValidClassDescriptor() {
    int len = content.length - 1;
    if (len < 3) {
      return false;
    }
    if (content[0] != 'L' || content[len - 1] != ';') {
      return false;
    }
    if (len != javaLangStringLength || content[len] != 0) {
      return isValidClassDescriptorSlow();
    }
    if (content[1] == '/' || content[len - 2] == '/') {
      return false;
    }
    for (int i = 1; i < len - 1; i++) {
      byte b = content[i];
      if (b <= 0) {
        return isValidClassDescriptorSlow();
      }
      if (b == '/') {
        if (content[i + 1] == '/') {
          return false;
        }
      } else if (!isRelaxedDexIdentifierAsciiByte(b)) {
        return false;
      }
    }
    return true;
  }

  private boolean isValidClassDescriptorSlow() {
    try {
      return DescriptorUtils.isValidClassDescriptor(decode());
    } catch (UTFDataFormatException e) {
      return false;
    }
  }

  public static boolean isValidSimpleName(AndroidApiLevel apiLevel, String string) {
    if (string.isEmpty()) {
      return false;
    }
    // space characters are not allowed prior to Android R
    if (apiLevel.isLessThan(AndroidApiLevel.R)) {
      int cp;
      for (int i = 0; i < string.length(); ) {
        cp = string.codePointAt(i);
        if (IdentifierUtils.isUnicodeSpace(cp)) {
          return false;
        }
        i += Character.charCount(cp);
      }
    }
    return true;
  }

  public boolean isValidSimpleName(AndroidApiLevel apiLevel) {
    int len = content.length - 1;
    if (len <= 0) {
      return false;
    }
    // space characters are not allowed prior to Android R
    if (apiLevel.isLessThan(AndroidApiLevel.R)) {
      if (len != javaLangStringLength || content[len] != 0) {
        return isValidSimpleNameSlow(apiLevel);
      }
      for (int i = 0; i < len; i++) {
        byte b = content[i];
        if (b <= 0) {
          return isValidSimpleNameSlow(apiLevel);
        }
        if (b == ' ') {
          return false;
        }
        assert !IdentifierUtils.isUnicodeSpace(b);
      }
    }
    return true;
  }

  private boolean isValidSimpleNameSlow(AndroidApiLevel apiLevel) {
    try {
      return isValidSimpleName(apiLevel, decode());
    } catch (UTFDataFormatException e) {
      return false;
    }
  }

  public String dump() {
    StringBuilder builder = new StringBuilder();
    builder.append(toString());
    builder.append(" [");
    for (int i = 0; i < content.length; i++) {
      if (i > 0) {
        builder.append(" ");
      }
      builder.append(Integer.toHexString(content[i] & 0xff));
    }
    builder.append("]");
    return builder.toString();
  }

  public boolean startsWith(DexString prefix) {
    return startsWith(prefix.content);
  }

  public boolean startsWith(String prefix) {
    return startsWith(encodeToMutf8(prefix));
  }

  public boolean startsWith(byte[] prefixContent) {
    if (content.length < prefixContent.length) {
      return false;
    }
    for (int i = 0; i < prefixContent.length - 1; i++) {
      if (content[i] != prefixContent[i]) {
        return false;
      }
    }
    return true;
  }

  public boolean contains(DexString s) {
    // TODO(b/146621590): This does not handle character boundaries correctly.
    int index = 0;
    while (content.length - index >= s.content.length) {
      int i = 0;
      while (i < s.content.length - 1 && content[index + i] == s.content[i]) {
        i++;
      }
      if (i == s.content.length - 1) {
        return true;
      }
      index++;
    }
    return false;
  }

  public boolean endsWith(DexString suffix) {
    return endsWith(suffix.content);
  }

  public boolean endsWith(String suffix) {
    return endsWith(encodeToMutf8(suffix));
  }

  private boolean endsWith(byte[] suffixContent) {
    if (content.length < suffixContent.length) {
      return false;
    }
    for (int i = content.length - suffixContent.length, j = 0; i < content.length; i++, j++) {
      if (content[i] != suffixContent[j]) {
        return false;
      }
    }
    return true;
  }

  // Returns the index at which all remaining characters are numbers. Returns -1 if the string does
  // not end with a number.
  public int getNumberSuffixStartIndex() {
    // TODO(b/146621590): This does not handle character boundaries correctly.
    if (content.length == 1) {
      assert isEmpty();
      return -1;
    }
    int i = content.length - 2;
    if (!isMutf8EncodedNumber(i)) {
      return -1;
    }
    while (i >= 1 && isMutf8EncodedNumber(i - 1)) {
      i--;
    }
    return i;
  }

  private boolean isMutf8EncodedNumber(int index) {
    byte element = content[index];
    return '0' <= element && element <= '9';
  }

  public DexString append(DexString suffix, DexItemFactory dexItemFactory) {
    return suffix.prepend(this, dexItemFactory);
  }

  public DexString prepend(String prefix, DexItemFactory dexItemFactory) {
    return prepend(dexItemFactory.createString(prefix), dexItemFactory);
  }

  public DexString prepend(DexString prefix, DexItemFactory dexItemFactory) {
    int newSize = prefix.javaLangStringLength + this.javaLangStringLength;
    // Each string ends with a 0 terminating byte, hence the +/- 1.
    byte[] newContent = new byte[prefix.content.length + this.content.length - 1];
    System.arraycopy(prefix.content, 0, newContent, 0, prefix.content.length - 1);
    System.arraycopy(
        this.content, 0, newContent, prefix.content.length - 1, this.content.length - 1);
    return dexItemFactory.createString(newSize, newContent);
  }

  public DexString withNewPrefix(
      DexString prefix, DexString rewrittenPrefix, DexItemFactory factory) {
    // Copy bytes over to avoid decoding/encoding cost.
    // Each string ends with a 0 terminating byte, hence the +/- 1.
    // Maintain the [[ at the beginning for array dimensions.
    assert prefix.startsWith("L") && rewrittenPrefix.startsWith("L");
    if (prefix.equals(rewrittenPrefix)) {
      return this;
    }
    // When concatinating two paths, we may end up adding a separator or removing a separator.
    // 'L' -> 'Lfoo/bar', for a string 'Lbaz/Qux' the result should be 'Lfoo/bar' + '/' + 'baz/Qux'.
    // 'Lfoo' -> 'L', for a string 'Lfoo/Qux' the result should be 'L' + Qux', thus we remove a '/'.
    boolean insertSeparator =
        prefix.javaLangStringLength == 1 && !rewrittenPrefix.endsWith(factory.descriptorSeparator);
    boolean removeSeparator =
        rewrittenPrefix.javaLangStringLength == 1 && !prefix.endsWith(factory.descriptorSeparator);
    int sizeAdjustment = 0;
    if (insertSeparator) {
      sizeAdjustment += 1;
    } else if (removeSeparator) {
      sizeAdjustment -= 1;
    }
    int arrayDim = getArrayDim();
    // In the case that prefix is 'L' we also insert a separator '/' after the destination
    int newSize =
        rewrittenPrefix.javaLangStringLength
            + this.javaLangStringLength
            - prefix.javaLangStringLength
            + sizeAdjustment;
    byte[] newContent =
        new byte
            [rewrittenPrefix.content.length
                + this.content.length
                - prefix.content.length
                + sizeAdjustment];
    // Write array dim.
    for (int i = 0; i < arrayDim; i++) {
      newContent[i] = ARRAY_CHARACTER;
    }
    // Write new prefix.
    System.arraycopy(
        rewrittenPrefix.content, 0, newContent, arrayDim, rewrittenPrefix.content.length - 1);
    // Account for target being an empty string as to not start the descriptor with '/'.
    int prefixIndex = prefix.content.length - 1;
    int rewrittenIndex = rewrittenPrefix.content.length - 1;
    if (removeSeparator) {
      prefixIndex += 1;
    } else if (insertSeparator) {
      newContent[rewrittenIndex] = '/';
      rewrittenIndex += 1;
    }
    // Write existing name - old prefix.
    System.arraycopy(
        this.content, prefixIndex, newContent, rewrittenIndex, this.content.length - prefixIndex);
    return factory.createString(newSize, newContent);
  }

  public DexString withoutArray(DexItemFactory factory) {
    int arrayDim = getArrayDim();
    if (arrayDim == 0) {
      return this;
    }
    byte[] newContent = new byte[content.length - arrayDim];
    System.arraycopy(this.content, arrayDim, newContent, 0, newContent.length);
    return factory.createString(this.javaLangStringLength - arrayDim, newContent);
  }

  private int getArrayDim() {
    int arrayDim = 0;
    while (content[arrayDim] == ARRAY_CHARACTER) {
      arrayDim++;
    }
    return arrayDim;
  }

  public DexString toArrayDescriptor(int dimensions, DexItemFactory dexItemFactory) {
    byte[] newContent = new byte[content.length + dimensions];
    Arrays.fill(newContent, 0, dimensions, (byte) '[');
    System.arraycopy(content, 0, newContent, dimensions, content.length);
    return dexItemFactory.createString(javaLangStringLength + dimensions, newContent);
  }

  public DexString toArrayElementDescriptor(DexItemFactory dexItemFactory) {
    assert getFirstByteAsChar() == '[';
    int newContentLength = content.length - 1;
    byte[] newContent = new byte[newContentLength];
    System.arraycopy(content, 1, newContent, 0, newContentLength);
    return dexItemFactory.createString(javaLangStringLength - 1, newContent);
  }
}
