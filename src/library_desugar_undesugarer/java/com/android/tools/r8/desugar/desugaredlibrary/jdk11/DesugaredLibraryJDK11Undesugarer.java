// Copyright (c) 2021, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

package com.android.tools.r8.desugar.desugaredlibrary.jdk11;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Enumeration;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

public class DesugaredLibraryJDK11Undesugarer {

  private static final long CONSTANT_TIME_FOR_ZIP_ENTRIES = 318211200000L;

  private static final Map<String, String> ownerMap =
      Map.ofEntries(
          Map.entry("java/util/DesugarTimeZone", "java/util/TimeZone"),
          Map.entry("java/lang/DesugarLong", "java/lang/Long"),
          Map.entry("java/lang/DesugarInteger", "java/lang/Integer"),
          Map.entry("java/lang/DesugarDouble", "java/lang/Double"),
          Map.entry("java/util/DesugarArrays", "java/util/Arrays"),
          Map.entry("java/lang/DesugarMath", "java/lang/Math"),
          Map.entry("java/io/DesugarBufferedReader", "java/io/BufferedReader"),
          Map.entry("java/io/DesugarInputStream", "java/io/InputStream"),
          Map.entry("sun/misc/DesugarUnsafe", "jdk/internal/misc/Unsafe"),
          Map.entry(
              "wrapper/adapter/HybridFileSystemProvider", "sun/nio/fs/DefaultFileSystemProvider"),
          Map.entry(
              "wrapper/adapter/HybridFileTypeDetector", "sun/nio/fs/DefaultFileTypeDetector"));

  public static void main(String[] args) {
    if (!Files.exists(Paths.get(args[0]))) {
      throw new RuntimeException("Undesugarer source not found: " + args[0]);
    }
    if (Files.exists(Paths.get(args[1]))) {
      throw new RuntimeException("Undesugarer destination already exists");
    }
    generateUndesugaredJar(Paths.get(args[0]), Paths.get(args[1]));
  }

  public static Path undesugaredJarJDK11(Path undesugarFolder, Path jdk11Jar) {
    String fileName = jdk11Jar.getFileName().toString();
    String newFileName = fileName.substring(0, fileName.length() - 4) + "_undesugared.jar";
    Path desugaredLibJDK11Undesugared = undesugarFolder.resolve(newFileName);
    return generateUndesugaredJar(jdk11Jar, desugaredLibJDK11Undesugared);
  }

  private static synchronized Path generateUndesugaredJar(Path from, Path to) {
    if (Files.exists(to)) {
      return to;
    }
    OpenOption[] options =
        new OpenOption[] {StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING};
    try (ZipOutputStream out =
        new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(to, options)))) {
      new DesugaredLibraryJDK11Undesugarer().undesugar(from, out);
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
    return to;
  }

  private void undesugar(Path desugaredLibraryFiles, ZipOutputStream out) throws IOException {
    try (ZipFile zipFile = new ZipFile(desugaredLibraryFiles.toFile(), StandardCharsets.UTF_8)) {
      Enumeration<? extends ZipEntry> entries = zipFile.entries();
      while (entries.hasMoreElements()) {
        ZipEntry entry = entries.nextElement();
        if (!entry.getName().endsWith(".class")) {
          continue;
        }
        // TODO(b/244273080): Remove from the jar.
        if (entry.getName().equals("sun/nio/fs/DefaultFileSystemProvider.class")
            || entry.getName().equals("sun/nio/fs/DefaultFileTypeDetector.class")) {
          continue;
        }
        byte[] bytes;
        try (InputStream input = zipFile.getInputStream(entry)) {
          bytes = input.readAllBytes();
        }
        byte[] rewrittenBytes = transformInvoke(bytes);
        writeStoredZipEntry(out, entry.getName(), rewrittenBytes);
      }
    }
  }

  private static void writeStoredZipEntry(ZipOutputStream out, String name, byte[] content)
      throws IOException {
    CRC32 crc = new CRC32();
    crc.update(content, 0, content.length);
    ZipEntry zipEntry = new ZipEntry(name);
    zipEntry.setMethod(ZipEntry.STORED);
    zipEntry.setSize(content.length);
    zipEntry.setCrc(crc.getValue());
    zipEntry.setTime(CONSTANT_TIME_FOR_ZIP_ENTRIES);
    out.putNextEntry(zipEntry);
    out.write(content, 0, content.length);
    out.closeEntry();
  }

  private byte[] transformInvoke(byte[] bytes) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(reader, 0);
    reader.accept(
        new ClassVisitor(Opcodes.ASM9, writer) {
          @Override
          public MethodVisitor visitMethod(
              int access, String name, String descriptor, String signature, String[] exceptions) {
            MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
            return new MethodVisitor(Opcodes.ASM9, mv) {
              @Override
              public void visitMethodInsn(
                  int opcode, String owner, String name, String descriptor, boolean isInterface) {
                if (opcode == Opcodes.INVOKESTATIC) {
                  if (ownerMap.containsKey(owner)) {
                    String nonDesugaredType = ownerMap.get(owner);
                    int firstTypeEnd = descriptor.indexOf(";");
                    int firstTypeStart = descriptor.indexOf("L");
                    String firstArg =
                        firstTypeEnd == -1
                            ? "NoFirstType"
                            : descriptor.substring(firstTypeStart + 1, firstTypeEnd);
                    int newOpcode;
                    String newDescriptor;
                    if (firstArg.equals(nonDesugaredType)) {
                      newOpcode = Opcodes.INVOKEVIRTUAL;
                      newDescriptor = "(" + descriptor.substring(firstTypeEnd + 1);
                    } else {
                      newOpcode = Opcodes.INVOKESTATIC;
                      newDescriptor = descriptor;
                    }
                    super.visitMethodInsn(
                        newOpcode, nonDesugaredType, name, newDescriptor, isInterface);
                    return;
                  }
                }
                super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
              }
            };
          }
        },
        0);
    return writer.toByteArray();
  }
}
