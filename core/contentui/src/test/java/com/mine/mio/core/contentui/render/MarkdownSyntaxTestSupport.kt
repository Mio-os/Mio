package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.flavour
import com.mine.mio.core.contentui.document.parser
import com.mine.mio.core.contentui.document.CompletionMode
import com.mine.mio.core.contentui.document.preprocessMarkdownForAst
import org.intellij.markdown.html.HtmlGenerator

/** Syntax probes use the production preprocessor; no second math or Markdown pipeline ships. */
internal data class Parsed(val html: String, val formulas: List<String>)

internal fun parseMarkdown(content: String, latex: Boolean = true): Parsed {
    val prepared = preprocessMarkdownForAst(content, latex, CompletionMode.STREAMING_REPAIR)
    return Parsed(HtmlGenerator(prepared.s2Text, parser.buildMarkdownTreeFromString(prepared.s2Text), flavour).generateHtml(),
        prepared.formulas)
}

internal fun extractMath(content: String, formulas: MutableList<String>): String {
    val prepared = preprocessMarkdownForAst(content, true, CompletionMode.STREAMING_REPAIR)
    formulas.addAll(prepared.formulas)
    return prepared.s2Text
}
