package com.mine.mio.feature.chat.message.parts.richtext

import org.intellij.markdown.html.HtmlGenerator
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

// Frozen, test-only legacy HTML oracle and disk-benchmark input. Production has
// no Markdown -> HTML -> DOM cache/render path. This deliberately uses the old
// generator independently of ChatDocumentCompiler for semantic differential tests.
internal data class Parsed(val html: String, val formulas: List<String>)

internal fun parseMarkdown(content: String, latex: Boolean = true): Parsed {
    val source = protectFenceLines(holdTrailingHalfTag(content))
    val formulas = mutableListOf<String>()
    val processed = if (latex) extractMath(source, formulas) else source
    return Parsed(HtmlGenerator(processed, parser.buildMarkdownTreeFromString(processed), flavour).generateHtml(), formulas)
}

internal class MarkdownArtifact(
    val formulas: List<String>,
    val document: Document,
    savedPrefix: IntArray? = null,
) {
    val blocks = document.body().childNodes()
    val blockPrefixChars: IntArray = savedPrefix ?: IntArray(0)
}

@Suppress("UNUSED_PARAMETER")
internal fun parseToArtifactCached(content: String, latex: Boolean, cacheResult: Boolean = true): MarkdownArtifact {
    val parsed = parseMarkdown(content, latex)
    val stage = HtmlStyleExtractor.extract(parsed.html)
    val document = Jsoup.parse(stage.html)
    val display = HtmlDisplaySanitizer.sanitize(document, content, stage)
    val actual = if (!display.fallback) document else Jsoup.parse("").apply {
        val paragraph = body().appendElement("p")
        HtmlDisplaySanitizer.plainText(content).split('\n').forEachIndexed { index, line ->
            if (index > 0) paragraph.appendElement("br")
            if (line.isNotEmpty()) paragraph.appendText(line)
        }
    }
    return MarkdownArtifact(parsed.formulas, actual)
}
