// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import java.io.InputStream
import java.io.StringReader
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.ArrayDeque
import java.util.Locale
import java.util.zip.ZipFile
import javax.swing.text.MutableAttributeSet
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLEditorKit
import javax.swing.text.html.parser.ParserDelegator
import org.commonmark.ext.front.matter.YamlFrontMatterBlock
import org.commonmark.ext.front.matter.YamlFrontMatterExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.Code
import org.commonmark.node.CustomBlock
import org.commonmark.node.CustomNode
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.Text
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

/** Verifies Markdown links, anchors, repo paths, and compiled R8 Java symbols in docs/skills. */
@UntrackedTask(
  because = "Checks existence of arbitrary referenced repo paths without snapshotting the full repo"
)
public abstract class CheckDocReferencesTask : DefaultTask() {

  @get:Internal public abstract val repoRoot: DirectoryProperty

  @get:Classpath public abstract val symbolJars: ConfigurableFileCollection

  @get:[InputFiles PathSensitive(PathSensitivity.RELATIVE)]
  public abstract val testSourceDirs: ConfigurableFileCollection

  @get:[InputFiles PathSensitive(PathSensitivity.RELATIVE)]
  public abstract val rootGuideFiles: ConfigurableFileCollection

  @get:[InputFiles PathSensitive(PathSensitivity.RELATIVE)]
  public abstract val docFiles: ConfigurableFileCollection

  @get:[InputFiles PathSensitive(PathSensitivity.RELATIVE)]
  public abstract val extraAnchorDocs: ConfigurableFileCollection

  @TaskAction
  public fun verify() {
    val root = repoRoot.get().asFile.toPath().toAbsolutePath().normalize()
    val parser =
      Parser.builder()
        .extensions(listOf(TablesExtension.create(), YamlFrontMatterExtension.create()))
        .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
        .build()

    val failures = mutableListOf<String>()
    val existingGuides =
      rootGuideFiles.files.filter { it.isFile }.map { it.toPath().toAbsolutePath().normalize() }
    if (existingGuides.isEmpty()) {
      failures.add("Missing root agent guide: expected AGENTS.md or GEMINI.md")
    }

    val mdFiles =
      (existingGuides + docFiles.files.map { it.toPath().toAbsolutePath().normalize() })
        .distinct()
        .sorted()
    val parsedDocs = mdFiles.associateWith { parseMarkdown(parser, it) }

    val anchorCache = mutableMapOf<Path, Set<String>>()
    for ((path, parsed) in parsedDocs) {
      anchorCache[path] = extractAnchors(parsed)
    }
    for (extra in extraAnchorDocs.files) {
      if (extra.isFile) {
        val norm = extra.toPath().toAbsolutePath().normalize()
        anchorCache.putIfAbsent(norm, extractAnchors(parseMarkdown(parser, norm)))
      }
    }

    val symbols = loadCompiledSymbols(symbolJars.files.map { it.toPath() })
    val testSrcRoots =
      testSourceDirs.files
        .map { it.toPath().toAbsolutePath().normalize() }
        .filter { Files.isDirectory(it) }
        .distinct()

    fun checkAnchor(loc: String, target: Path, fragment: String, desc: String) {
      val norm = target.toAbsolutePath().normalize()
      val anchors = anchorCache[norm]
      if (anchors == null) {
        failures.add(
          "${loc}anchor target ${relPath(root, norm)} is not declared in extraAnchorDocs " +
            "in d8_r8/project_testing/build.gradle.kts ($desc)"
        )
        return
      }
      if (fragment.isEmpty() || fragment !in anchors) {
        val avail =
          if (anchors.isEmpty()) {
            "none"
          } else {
            anchors.sorted().take(15).joinToString(", ") { "#$it" }
          }
        failures.add(
          "${loc}missing anchor '#$fragment' in ${relPath(root, norm)} ($desc; available: $avail)"
        )
      }
    }

    for ((mdFile, parsed) in parsedDocs) {
      val relFile = relPath(root, mdFile)
      for (link in parsed.links) {
        checkLink(root, mdFile, "$relFile:${link.line}: ", link.url.trim(), failures, ::checkAnchor)
      }
      for (span in parsed.codeSpans) {
        val loc = "$relFile:${span.line}: "
        when {
          REPO_PREFIXES.any { span.value.startsWith(it) } ->
            checkRepoPathSpan(root, loc, span.value, failures, ::checkAnchor)
          span.value.startsWith(R8_PACKAGE_PREFIX) ->
            checkJavaSymbolSpan(loc, span.value, symbols, testSrcRoots, failures)
        }
      }
    }

    if (failures.isNotEmpty()) {
      throw GradleException(
        "Broken documentation or skill references:\n" + failures.joinToString("\n")
      )
    }
  }

  private fun parseMarkdown(parser: Parser, path: Path): ParsedMarkdown {
    val doc = parser.parse(Files.readString(path, StandardCharsets.UTF_8))
    val headings = mutableListOf<String>()
    val links = mutableListOf<MarkdownLink>()
    val codeSpans = mutableListOf<CodeSpan>()
    val html = mutableListOf<String>()

    fun lineOf(node: Node): Int = (node.sourceSpans.firstOrNull()?.lineIndex ?: 0) + 1

    doc.accept(
      object : AbstractVisitor() {
        override fun visit(heading: Heading) {
          headings.add(extractText(heading))
          visitChildren(heading)
        }

        override fun visit(link: Link) {
          links.add(MarkdownLink(lineOf(link), link.destination ?: ""))
          visitChildren(link)
        }

        override fun visit(image: Image) {
          links.add(MarkdownLink(lineOf(image), image.destination ?: ""))
          visitChildren(image)
        }

        override fun visit(code: Code) {
          codeSpans.add(CodeSpan(lineOf(code), code.literal.replace('\n', ' ').trim()))
        }

        override fun visit(htmlInline: HtmlInline) {
          if (!htmlInline.literal.trimStart().startsWith("<!--")) {
            html.add(htmlInline.literal)
          }
        }

        override fun visit(htmlBlock: HtmlBlock) {
          if (!htmlBlock.literal.trimStart().startsWith("<!--")) {
            html.add(htmlBlock.literal)
          }
        }

        override fun visit(fencedCodeBlock: FencedCodeBlock) {}

        override fun visit(indentedCodeBlock: IndentedCodeBlock) {}

        override fun visit(customBlock: CustomBlock) {
          if (customBlock !is YamlFrontMatterBlock) {
            visitChildren(customBlock)
          }
        }

        override fun visit(customNode: CustomNode) {
          visitChildren(customNode)
        }
      }
    )
    return ParsedMarkdown(headings, links, codeSpans, html)
  }

  private fun extractText(node: Node): String = buildString {
    node.accept(
      object : AbstractVisitor() {
        override fun visit(text: Text) {
          append(text.literal)
        }

        override fun visit(code: Code) {
          append(code.literal)
        }
      }
    )
  }

  private fun extractAnchors(parsed: ParsedMarkdown): Set<String> {
    val anchors = linkedSetOf<String>()
    val headingCounts = mutableMapOf<String, Int>()
    for (heading in parsed.headings) {
      val base = slugifyHeading(heading)
      if (base.isNotEmpty()) {
        val count = headingCounts.getOrDefault(base, 0)
        headingCounts[base] = count + 1
        anchors.add(if (count == 0) base else "$base-$count")
      }
    }
    val htmlParser = ParserDelegator()
    val callback =
      object : HTMLEditorKit.ParserCallback() {
        override fun handleStartTag(t: HTML.Tag, a: MutableAttributeSet, pos: Int) {
          if (HTML.Tag.A == t) {
            listOf(HTML.Attribute.NAME, HTML.Attribute.ID).forEach { attr ->
              val value = a.getAttribute(attr)?.toString()
              if (!value.isNullOrEmpty()) {
                anchors.add(value)
              }
            }
          }
        }
      }
    for (snippet in parsed.html) {
      htmlParser.parse(StringReader(snippet), callback, true)
    }
    return anchors
  }

  private fun slugifyHeading(text: String): String = buildString {
    for (ch in text.trim().lowercase(Locale.ROOT)) {
      when {
        ch.isLetterOrDigit() || ch == '_' || ch == '-' -> append(ch)
        ch == ' ' -> append('-')
      }
    }
  }

  private fun checkLink(
    root: Path,
    currentFile: Path,
    loc: String,
    dest: String,
    failures: MutableList<String>,
    checkAnchor: (String, Path, String, String) -> Unit,
  ) {
    if (dest.isEmpty()) {
      failures.add("${loc}empty Markdown link destination")
      return
    }
    if (dest.startsWith("//")) {
      return
    }
    try {
      if (URI(dest).scheme != null) {
        return
      }
    } catch (_: URISyntaxException) {
      if (dest.startsWith("http://") || dest.startsWith("https://")) {
        return
      }
    }
    val hash = dest.indexOf('#')
    val pathPart = if (hash >= 0) dest.substring(0, hash) else dest
    val fragment = if (hash >= 0) dest.substring(hash + 1) else null
    if (pathPart.startsWith("/")) {
      failures.add("${loc}root-relative link '$dest' is not portable to Gitiles")
      return
    }
    val target =
      if (pathPart.isEmpty()) currentFile else currentFile.parent.resolve(pathPart).normalize()
    if (!target.startsWith(root)) {
      failures.add("${loc}relative link escapes repository root: $dest")
      return
    }
    if (!Files.exists(target)) {
      failures.add("${loc}broken relative link target: $dest")
    } else if (fragment != null && target.toString().lowercase(Locale.ROOT).endsWith(".md")) {
      checkAnchor(loc, target, fragment, "link: $dest")
    }
  }

  private fun checkRepoPathSpan(
    root: Path,
    loc: String,
    text: String,
    failures: MutableList<String>,
    checkAnchor: (String, Path, String, String) -> Unit,
  ) {
    if ("..." in text || text.any { it in "<>*{} \t" }) {
      return
    }
    val hash = text.indexOf('#')
    val pathPart = if (hash >= 0) text.substring(0, hash) else text
    val hasMdFragment = hash >= 0 && pathPart.lowercase(Locale.ROOT).endsWith(".md")
    val resolved = root.resolve(if (hasMdFragment) pathPart else text).normalize()
    if (!Files.exists(resolved)) {
      failures.add("${loc}missing repository path: `$text`")
    } else if (hasMdFragment) {
      checkAnchor(loc, resolved, text.substring(hash + 1), "span: `$text`")
    }
  }

  private fun checkJavaSymbolSpan(
    loc: String,
    text: String,
    symbols: Map<String, ClassSymbols>,
    testSrcRoots: List<Path>,
    failures: MutableList<String>,
  ) {
    if (text.any { it in "<>*{}() \t" }) {
      return
    }
    val hash = text.indexOf('#')
    val cls = if (hash >= 0) text.substring(0, hash) else text
    val member = if (hash >= 0 && hash + 1 < text.length) text.substring(hash + 1) else null
    val parts = cls.split('.')
    if (parts.any { it.isEmpty() }) {
      return
    }
    val classIdx = (4 until parts.size).firstOrNull { parts[it][0].isUpperCase() } ?: return
    if (cls in symbols) {
      if (member != null && !hasMemberInHierarchy(cls, member, symbols)) {
        failures.add("${loc}member '$member' not found in $cls or its in-repo supertypes: `$text`")
      }
      return
    }
    if (member == null) {
      val relJava = parts.subList(0, classIdx + 1).joinToString("/") + ".java"
      if (testSrcRoots.any { Files.isRegularFile(it.resolve(relJava)) }) {
        return
      }
    }
    failures.add("${loc}missing Java class or nested type: `$text`")
  }

  private fun hasMemberInHierarchy(
    startClass: String,
    member: String,
    symbols: Map<String, ClassSymbols>,
  ): Boolean {
    val queue = ArrayDeque<String>()
    val visited = mutableSetOf<String>()
    queue.add(startClass)
    while (queue.isNotEmpty()) {
      val cur = queue.removeFirst()
      if (!visited.add(cur)) {
        continue
      }
      val info = symbols[cur] ?: continue
      if (member in info.members) {
        return true
      }
      for (sup in info.supertypes) {
        if (sup !in visited) {
          queue.addLast(sup)
        }
      }
    }
    return false
  }

  private fun loadCompiledSymbols(jars: List<Path>): Map<String, ClassSymbols> {
    val out = mutableMapOf<String, ClassSymbols>()
    for (jar in jars) {
      if (!Files.isRegularFile(jar)) {
        continue
      }
      ZipFile(jar.toFile()).use { zip ->
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
          val entry = entries.nextElement()
          if (!entry.isDirectory && entry.name.endsWith(".class")) {
            zip.getInputStream(entry).use { readClass(it, out) }
          }
        }
      }
    }
    return out
  }

  private fun readClass(input: InputStream, out: MutableMap<String, ClassSymbols>) {
    ClassReader(input)
      .accept(
        object : ClassVisitor(Opcodes.ASM9) {
          private var current: ClassSymbols? = null

          override fun visit(
            version: Int,
            access: Int,
            name: String,
            signature: String?,
            superName: String?,
            interfaces: Array<out String>?,
          ) {
            if (!name.startsWith(R8_INTERNAL_PREFIX) || (access and Opcodes.ACC_SYNTHETIC) != 0) {
              return
            }
            val symbols = ClassSymbols()
            if (superName != null && superName.startsWith(R8_INTERNAL_PREFIX)) {
              symbols.supertypes.add(toSourceName(superName))
            }
            interfaces?.forEach { iface ->
              if (iface.startsWith(R8_INTERNAL_PREFIX)) {
                symbols.supertypes.add(toSourceName(iface))
              }
            }
            current = symbols
            out[toSourceName(name)] = symbols
          }

          override fun visitField(
            access: Int,
            name: String,
            descriptor: String,
            signature: String?,
            value: Any?,
          ): FieldVisitor? {
            if ((access and Opcodes.ACC_SYNTHETIC) == 0) {
              current?.members?.add(name)
            }
            return null
          }

          override fun visitMethod(
            access: Int,
            name: String,
            descriptor: String,
            signature: String?,
            exceptions: Array<out String>?,
          ): MethodVisitor? {
            if ((access and Opcodes.ACC_SYNTHETIC) == 0 && name != "<init>" && name != "<clinit>") {
              current?.members?.add(name)
            }
            return null
          }
        },
        ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES,
      )
  }

  private fun toSourceName(internalName: String): String =
    internalName.replace('/', '.').replace('$', '.')

  private fun relPath(root: Path, path: Path): String =
    root.relativize(path).toString().replace('\\', '/')

  private data class ParsedMarkdown(
    val headings: List<String>,
    val links: List<MarkdownLink>,
    val codeSpans: List<CodeSpan>,
    val html: List<String>,
  )

  private data class MarkdownLink(val line: Int, val url: String)

  private data class CodeSpan(val line: Int, val value: String)

  private class ClassSymbols {
    val members: MutableSet<String> = mutableSetOf()
    val supertypes: MutableSet<String> = mutableSetOf()
  }

  private companion object {
    val REPO_PREFIXES = listOf("src/", "doc/", "tools/", "d8_r8/", ".agents/")
    const val R8_PACKAGE_PREFIX = "com.android.tools.r8."
    const val R8_INTERNAL_PREFIX = "com/android/tools/r8/"
  }
}
