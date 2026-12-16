// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI.create
import java.net.URLClassLoader
import java.nio.charset.StandardCharsets
import java.nio.file.FileSystems.newFileSystem
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.UntrackedTask
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault

private const val GIT_HEAD_SHA_LENGTH: Int = 40
private const val EXCLDEPS_SUFFIX: String = "+excldeps"
private const val MAP_HASH_LENGTH: Int = 64
private const val MAP_ID_PLACEHOLDER_CHAR: Char = '^'

internal fun makeMapIdPlaceholder(length: Int): String {
  require(length > 0) { "Map ID placeholder length must be positive, got $length" }
  return MAP_ID_PLACEHOLDER_CHAR.toString().repeat(length)
}

private fun validateMapId(mapId: String) {
  check(mapId.isNotEmpty()) { "Map ID must not be empty" }
  check(
    mapId.all { c ->
      c.code in 0x21..0x7E && c != '"' && c != '\\' && c != '%' && c != MAP_ID_PLACEHOLDER_CHAR
    }
  ) {
    "Unsupported characters in map ID '$mapId' for length-preserving stamping"
  }
}

private fun validateGitHeadSha(sha: String) {
  check(sha.length == GIT_HEAD_SHA_LENGTH && sha.all { it in '0'..'9' || it in 'a'..'f' }) {
    "Expected $GIT_HEAD_SHA_LENGTH-char lowercase hex git HEAD SHA, got '$sha'"
  }
}

/**
 * Computes and writes the final R8 library map ID (`git rev-parse HEAD` + optional `+excldeps` on
 * `main`, or `Version.LABEL` on release branches) at execution time so reading git HEAD stays out
 * of Gradle's configuration cache.
 */
@UntrackedTask(because = "Queries git HEAD directly on main")
public abstract class WriteR8MapIdTask : DefaultTask() {
  @get:Inject public abstract val execOperations: ExecOperations

  @get:Classpath public abstract val r8compilerClasspath: ConfigurableFileCollection

  @get:Input
  public val excludingDepsVariant: Property<Boolean> =
    project.objects.property(Boolean::class.java).convention(false)

  @get:Internal public abstract val workingDir: DirectoryProperty

  @get:OutputFile public abstract val outputFile: RegularFileProperty

  @TaskAction
  public fun write() {
    val versionLabel = getVersionLabel(r8compilerClasspath.single())
    val mapId =
      if (versionLabel == "main") {
        val output = ByteArrayOutputStream()
        execOperations.exec {
          commandLine("git", "rev-parse", "HEAD")
          standardOutput = output
          workingDir = this@WriteR8MapIdTask.workingDir.get().asFile
        }
        val sha = String(output.toByteArray(), StandardCharsets.UTF_8).trim()
        validateGitHeadSha(sha)
        sha + if (excludingDepsVariant.get()) EXCLDEPS_SUFFIX else ""
      } else {
        versionLabel
      }
    validateMapId(mapId)
    val file = outputFile.get().asFile
    file.parentFile?.mkdirs()
    if (!file.isFile || file.readText(StandardCharsets.UTF_8) != mapId) {
      file.writeText(mapId, StandardCharsets.UTF_8)
    }
  }
}

/**
 * Stamps the final map ID from [mapIdFile] into the unstamped outputs produced by
 * [CreateR8LibraryTask].
 */
@DisableCachingByDefault(because = "Large inputs/outputs and stamping is fast (~1-2s)")
public abstract class StampR8LibraryTask : DefaultTask() {
  @get:[InputFile PathSensitive(PathSensitivity.NONE)]
  public abstract val inputJar: RegularFileProperty
  @get:[InputFile PathSensitive(PathSensitivity.NONE)]
  public abstract val inputPgConfig: RegularFileProperty
  @get:[InputFile PathSensitive(PathSensitivity.NONE)]
  public abstract val inputPgMap: RegularFileProperty
  @get:[InputFile PathSensitive(PathSensitivity.NONE)]
  public abstract val inputPartitionMap: RegularFileProperty
  @get:[InputFile PathSensitive(PathSensitivity.NONE)]
  public abstract val mapIdFile: RegularFileProperty
  @get:[Classpath Optional]
  public abstract val expectedUnstampedClassesJar: RegularFileProperty

  @get:OutputFile public abstract val outputJar: RegularFileProperty
  @get:OutputFile public abstract val outputPgConfig: RegularFileProperty
  @get:OutputFile public abstract val outputPgMap: RegularFileProperty
  @get:OutputFile public abstract val outputPartitionMap: RegularFileProperty

  public fun setInputFrom(unstamped: TaskProvider<CreateR8LibraryTask>) {
    inputJar.set(unstamped.flatMap { it.outputJar })
    inputPgConfig.set(unstamped.flatMap { it.outputPgConfig })
    inputPgMap.set(unstamped.flatMap { it.outputPgMap })
    inputPartitionMap.set(unstamped.flatMap { it.outputPartitionMap })
    expectedUnstampedClassesJar.set(unstamped.flatMap { it.replaceInOutputJar })
  }

  public fun setOutputJarFile(jarFile: File) {
    setR8LibraryOutputFiles(jarFile, outputJar, outputPgConfig, outputPgMap, outputPartitionMap)
  }

  @TaskAction
  public fun stamp() {
    stampR8Library(
      inJarFile = inputJar.get().asFile,
      inPgConfigFile = inputPgConfig.get().asFile,
      inPgMapFile = inputPgMap.get().asFile,
      inPartitionMapFile = inputPartitionMap.get().asFile,
      outJarFile = outputJar.get().asFile,
      outPgConfigFile = outputPgConfig.get().asFile,
      outPgMapFile = outputPgMap.get().asFile,
      outPartitionMapFile = outputPartitionMap.get().asFile,
      targetMapId = mapIdFile.get().asFile.readText(StandardCharsets.UTF_8).trim(),
      expectedUnstampedClassesJar = expectedUnstampedClassesJar.orNull?.asFile,
      tempDir = temporaryDir,
    )
  }
}

public class StampedR8Library(
  public val task: TaskProvider<StampR8LibraryTask>,
  /** Unstamped mapping file for `-applymapping` consumers that ignore `# pg_map_id:` headers. */
  public val applyMappingFile: Provider<RegularFile>,
)

public fun Project.registerStampedR8Library(
  name: String,
  outputJar: File,
  r8compilerClasspath: Any,
  excludingDepsVariant: Boolean = false,
  configure: CreateR8LibraryTask.() -> Unit,
): StampedR8Library {
  val writeMapId =
    tasks.register<WriteR8MapIdTask>("write${name.replaceFirstChar { it.uppercaseChar() }}MapId") {
      this.r8compilerClasspath.from(r8compilerClasspath)
      this.excludingDepsVariant.set(excludingDepsVariant)
      workingDir.set(project.isolated.rootProject.projectDirectory)
      outputFile.set(layout.buildDirectory.file("map-ids/${outputJar.name}.map-id.txt"))
    }
  val unstamped =
    tasks.register<CreateR8LibraryTask>("${name}Unstamped") {
      this.r8compilerClasspath.from(r8compilerClasspath)
      mapIdLength.set(
        writeMapId
          .flatMap { it.outputFile }
          .map { file ->
            val mapId = file.asFile.readText(StandardCharsets.UTF_8).trim()
            validateMapId(mapId)
            mapId.length
          }
      )
      configure()
      setOutputJarFile(layout.buildDirectory.file("unstamped-libs/${outputJar.name}").get().asFile)
    }
  val stamped =
    tasks.register<StampR8LibraryTask>(name) {
      setInputFrom(unstamped)
      mapIdFile.set(writeMapId.flatMap { it.outputFile })
      setOutputJarFile(outputJar)
    }
  return StampedR8Library(task = stamped, applyMappingFile = unstamped.flatMap { it.outputPgMap })
}

private fun getVersionLabel(jarFile: File): String {
  val classLoader =
    URLClassLoader(
      arrayOf(jarFile.toURI().toURL()),
      // Pass null as the parent to prevent loading classes from the current Gradle/system classpath
      null,
    )

  try {
    val versionClass = classLoader.loadClass("com.android.tools.r8.Version")
    val labelField = versionClass.getField("LABEL")
    return labelField.get(null) as String
  } catch (e: ClassNotFoundException) {
    throw GradleException(
      "The class 'com.android.tools.r8.Version' was not found in the provided JAR.",
      e,
    )
  } catch (e: NoSuchFieldException) {
    throw GradleException("The field 'LABEL' does not exist in 'com.android.tools.r8.Version'.", e)
  } finally {
    classLoader.close()
  }
}

private data class ParsedMapPreamble(
  val preambleEndOffset: Int,
  val mapId: String,
  val mapHash: String,
)

private fun parseMapPreamble(mapBytes: ByteArray, sourceName: String): ParsedMapPreamble {
  var offset = 0
  val lines = mutableListOf<String>()
  while (offset < mapBytes.size && mapBytes[offset] == '#'.code.toByte()) {
    val lineEnd = indexOfByte(mapBytes, '\n'.code.toByte(), offset)
    check(lineEnd != -1) { "Unterminated preamble comment line in $sourceName" }
    val line = String(mapBytes, offset, lineEnd - offset, StandardCharsets.UTF_8)
    check(!line.endsWith('\r')) { "Unexpected CRLF line ending in preamble of $sourceName" }
    lines.add(line)
    offset = lineEnd + 1
  }
  check(lines.isNotEmpty()) { "Missing ProGuard map preamble in $sourceName" }

  val mapId = extractUniquePreambleValue(lines, "# pg_map_id: ", sourceName)
  val mapHash = extractUniquePreambleValue(lines, "# pg_map_hash: SHA-256 ", sourceName)
  check(mapHash.length == MAP_HASH_LENGTH && mapHash.all { it in '0'..'9' || it in 'a'..'f' }) {
    "Expected $MAP_HASH_LENGTH-char lowercase hex pg_map_hash in $sourceName, got '$mapHash'"
  }
  return ParsedMapPreamble(preambleEndOffset = offset, mapId = mapId, mapHash = mapHash)
}

private fun extractUniquePreambleValue(
  preambleLines: List<String>,
  prefix: String,
  sourceName: String,
): String {
  val matches = preambleLines.filter { it.startsWith(prefix) }
  check(matches.size == 1) {
    "Expected exactly 1 '$prefix' preamble line in $sourceName, found ${matches.size}"
  }
  return matches.single().removePrefix(prefix)
}

private class StampSpec(val placeholder: String, targetMapId: String, val mapHash: String) {
  val placeholderBytes: ByteArray = placeholder.toByteArray(StandardCharsets.UTF_8)
  val mapIdLinePattern: ByteArray =
    "# pg_map_id: $placeholder\n".toByteArray(StandardCharsets.UTF_8)
  val mapIdLineReplacement: ByteArray =
    "# pg_map_id: $targetMapId\n".toByteArray(StandardCharsets.UTF_8)
  val expectedHashLine: ByteArray =
    "# pg_map_hash: SHA-256 $mapHash\n".toByteArray(StandardCharsets.UTF_8)
  val markerPattern: ByteArray =
    "\"pg-map-id\":\"$placeholder\"".toByteArray(StandardCharsets.UTF_8)
  val markerReplacement: ByteArray =
    "\"pg-map-id\":\"$targetMapId\"".toByteArray(StandardCharsets.UTF_8)
  val sourceFilePattern: ByteArray =
    "R8_${placeholder}_${mapHash}".toByteArray(StandardCharsets.UTF_8)
  val sourceFileReplacement: ByteArray =
    "R8_${targetMapId}_${mapHash}".toByteArray(StandardCharsets.UTF_8)
}

private fun stampR8Library(
  inJarFile: File,
  inPgConfigFile: File,
  inPgMapFile: File,
  inPartitionMapFile: File,
  outJarFile: File,
  outPgConfigFile: File,
  outPgMapFile: File,
  outPartitionMapFile: File,
  targetMapId: String,
  expectedUnstampedClassesJar: File?,
  tempDir: File,
) {
  validateMapId(targetMapId)
  tempDir.mkdirs()
  outJarFile.parentFile?.mkdirs()
  outPgConfigFile.parentFile?.mkdirs()
  outPgMapFile.parentFile?.mkdirs()
  outPartitionMapFile.parentFile?.mkdirs()

  val mapBytes = inPgMapFile.readBytes()
  val preamble = parseMapPreamble(mapBytes, inPgMapFile.path)
  val expectedPlaceholder = makeMapIdPlaceholder(targetMapId.length)

  check(preamble.mapId == expectedPlaceholder) {
    "Expected pg_map_id placeholder '$expectedPlaceholder' in ${inPgMapFile.path}, " +
      "got '${preamble.mapId}'"
  }

  val spec = StampSpec(expectedPlaceholder, targetMapId, preamble.mapHash)

  stampProguardMap(inPgMapFile, outPgMapFile, mapBytes, preamble.preambleEndOffset, spec, tempDir)
  verifyAndCopyProguardConfig(inPgConfigFile, outPgConfigFile, spec, tempDir)
  stampPartitionMap(inPartitionMapFile, outPartitionMapFile, inPgMapFile.path, spec, tempDir)
  stampJar(inJarFile, outJarFile, expectedUnstampedClassesJar, spec, tempDir)
}

private fun stampProguardMap(
  inPgMapFile: File,
  outPgMapFile: File,
  mapBytes: ByteArray,
  preambleEndOffset: Int,
  spec: StampSpec,
  tempDir: File,
) {
  val mapReplacements =
    replaceExactInPlace(
      mapBytes,
      spec.mapIdLinePattern,
      spec.mapIdLineReplacement,
      fromIndex = 0,
      toIndex = preambleEndOffset,
    )
  check(mapReplacements == 1) {
    "Expected exactly 1 pg_map_id preamble replacement in ${inPgMapFile.path}, " +
      "replaced $mapReplacements"
  }
  assertNoLeftoverPlaceholder(mapBytes, spec.placeholderBytes, spec.placeholder, inPgMapFile.path)
  writeAtomically(mapBytes, outPgMapFile, tempDir, "stamped.map")
}

private fun verifyAndCopyProguardConfig(
  inPgConfigFile: File,
  outPgConfigFile: File,
  spec: StampSpec,
  tempDir: File,
) {
  val configBytes = inPgConfigFile.readBytes()
  assertNoLeftoverPlaceholder(
    configBytes,
    spec.placeholderBytes,
    spec.placeholder,
    inPgConfigFile.path,
  )
  writeAtomically(configBytes, outPgConfigFile, tempDir, "stamped.config")
}

private fun stampPartitionMap(
  inPartitionMapFile: File,
  outPartitionMapFile: File,
  pgMapPath: String,
  spec: StampSpec,
  tempDir: File,
) {
  val tempPartitionMap = File(tempDir, "stamped_map.zip")
  Files.copy(
    inPartitionMapFile.toPath(),
    tempPartitionMap.toPath(),
    StandardCopyOption.REPLACE_EXISTING,
  )
  newFileSystem(create("jar:${tempPartitionMap.toPath().toUri()}"), mapOf("create" to "false"))
    .use { zipfs ->
      val metadataPath = zipfs.getPath("METADATA")
      check(Files.exists(metadataPath)) { "Missing METADATA entry in ${inPartitionMapFile.path}" }
      val metadataBytes = Files.readAllBytes(metadataPath)
      check(indexOfBytes(metadataBytes, spec.expectedHashLine) != -1) {
        "Partition map METADATA in ${inPartitionMapFile.path} does not match pg_map_hash " +
          "${spec.mapHash} from $pgMapPath"
      }
      val count =
        replaceExactInPlace(metadataBytes, spec.mapIdLinePattern, spec.mapIdLineReplacement)
      check(count == 1) {
        "Expected exactly 1 pg_map_id placeholder in METADATA of ${inPartitionMapFile.path}, " +
          "found $count"
      }
      assertNoLeftoverPlaceholder(
        metadataBytes,
        spec.placeholderBytes,
        spec.placeholder,
        "${inPartitionMapFile.path}!METADATA",
      )
      Files.write(metadataPath, metadataBytes)
    }
  Files.move(
    tempPartitionMap.toPath(),
    outPartitionMapFile.toPath(),
    StandardCopyOption.REPLACE_EXISTING,
  )
}

private fun stampJar(
  inJarFile: File,
  outJarFile: File,
  expectedUnstampedClassesJar: File?,
  spec: StampSpec,
  tempDir: File,
) {
  val expectedUnstampedClasses =
    if (expectedUnstampedClassesJar != null) {
      ZipFile(expectedUnstampedClassesJar).use { zip ->
        zip
          .entries()
          .asSequence()
          .filter { !it.isDirectory && it.name.endsWith(".class") }
          .map { it.name }
          .toSet()
      }
    } else {
      emptySet()
    }
  val seenUnstampedClasses = mutableSetOf<String>()
  val tempJar = File(tempDir, "stamped.jar")
  var stampedClassCount = 0
  ZipFile(inJarFile).use { zipIn ->
    ZipOutputStream(BufferedOutputStream(FileOutputStream(tempJar))).use { zipOut ->
      for (entry in zipIn.entries()) {
        if (entry.isDirectory) {
          zipOut.putNextEntry(ZipEntry(entry.name).apply { time = entry.time })
          zipOut.closeEntry()
          continue
        }
        val entryBytes = zipIn.getInputStream(entry).use { it.readBytes() }
        if (entry.name.endsWith(".class")) {
          val markerCount =
            replaceExactInPlace(entryBytes, spec.markerPattern, spec.markerReplacement)
          val sourceFileCount =
            replaceExactInPlace(entryBytes, spec.sourceFilePattern, spec.sourceFileReplacement)
          if (entry.name in expectedUnstampedClasses) {
            check(markerCount == 0 && sourceFileCount == 0) {
              "Expected replaced class ${entry.name} to have 0 map ID placeholders, " +
                "found marker=$markerCount, sourceFile=$sourceFileCount"
            }
            seenUnstampedClasses.add(entry.name)
          } else {
            check(markerCount == 1 && sourceFileCount == 1) {
              "Expected exactly 1 marker and 1 SourceFile placeholder in ${entry.name}, " +
                "found marker=$markerCount, sourceFile=$sourceFileCount"
            }
            stampedClassCount++
          }
        }
        assertNoLeftoverPlaceholder(
          entryBytes,
          spec.placeholderBytes,
          spec.placeholder,
          "${inJarFile.path}!${entry.name}",
        )
        val outEntry =
          if (entry.method == ZipEntry.STORED) {
            ZipEntry(entry.name).apply {
              time = entry.time
              method = ZipEntry.STORED
              size = entryBytes.size.toLong()
              compressedSize = entryBytes.size.toLong()
              crc = CRC32().apply { update(entryBytes) }.value
            }
          } else {
            ZipEntry(entry.name).apply {
              time = entry.time
              method = ZipEntry.DEFLATED
            }
          }
        zipOut.putNextEntry(outEntry)
        zipOut.write(entryBytes)
        zipOut.closeEntry()
      }
    }
  }
  check(stampedClassCount > 0) {
    "Expected to stamp at least one class in ${inJarFile.path}, stamped 0"
  }
  val missingUnstamped = expectedUnstampedClasses - seenUnstampedClasses
  check(missingUnstamped.isEmpty()) {
    "Expected replaced classes from ${expectedUnstampedClassesJar?.path} were not present in " +
      "${inJarFile.path}: $missingUnstamped"
  }
  Files.move(tempJar.toPath(), outJarFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
}

private fun assertNoLeftoverPlaceholder(
  data: ByteArray,
  placeholderBytes: ByteArray,
  placeholderText: String,
  location: String,
) {
  val found = indexOfBytes(data, placeholderBytes)
  check(found == -1) {
    "Found unexpected occurrence of map ID placeholder '$placeholderText' at byte offset $found " +
      "in $location. This either means R8 embedded pg_map_id in a new location that " +
      "StampR8LibraryTask must also stamp, or is a false-positive match against the placeholder " +
      "string '$placeholderText' (especially possible for short release version labels)."
  }
}

private fun writeAtomically(data: ByteArray, destination: File, tempDir: File, tempName: String) {
  val tempFile = File(tempDir, tempName)
  tempFile.writeBytes(data)
  Files.move(tempFile.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
}

private fun replaceExactInPlace(
  data: ByteArray,
  pattern: ByteArray,
  replacement: ByteArray,
  fromIndex: Int = 0,
  toIndex: Int = data.size,
): Int {
  require(pattern.size == replacement.size) {
    "In-place replacement requires equal lengths (${pattern.size} != ${replacement.size})"
  }
  var count = 0
  var pos = fromIndex
  while (true) {
    val found = indexOfBytes(data, pattern, pos, toIndex)
    if (found == -1) break
    System.arraycopy(replacement, 0, data, found, replacement.size)
    count++
    pos = found + pattern.size
  }
  return count
}

private fun indexOfByte(data: ByteArray, target: Byte, fromIndex: Int): Int {
  var i = fromIndex
  while (i < data.size) {
    if (data[i] == target) return i
    i++
  }
  return -1
}

private fun indexOfBytes(
  data: ByteArray,
  pattern: ByteArray,
  fromIndex: Int = 0,
  toIndex: Int = data.size,
): Int {
  val limit = toIndex - pattern.size
  if (pattern.isEmpty() || fromIndex > limit) return -1
  val first = pattern[0]
  var i = fromIndex
  while (i <= limit) {
    if (data[i] == first) {
      var j = 1
      while (j < pattern.size && data[i + j] == pattern[j]) {
        j++
      }
      if (j == pattern.size) return i
    }
    i++
  }
  return -1
}
