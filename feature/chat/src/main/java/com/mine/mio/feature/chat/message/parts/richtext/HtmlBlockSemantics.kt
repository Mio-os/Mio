package com.mine.mio.feature.chat.message.parts.richtext

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// Block boundaries used only by the authorized HTML-context adapter and whitespace
// trimming. These are semantic helpers, not a second DOM rendering pipeline.
internal val HtmlContainerTags = setOf(
    "div", "section", "article", "main", "aside", "header", "footer", "figure", "figcaption",
)
internal val HtmlDispatchBlockTags = HtmlContainerTags + setOf(
    "p", "pre", "blockquote", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "details", "center", "ul", "ol", "table",
)
internal fun Element.hasBlockChildren(): Boolean = children().any { it.tagName().lowercase() in HtmlDispatchBlockTags }

internal data class DetailsParts(val summary: Element?, val body: List<Node>, val openByDefault: Boolean)
internal fun Element.detailsParts(): DetailsParts {
    val summary = children().firstOrNull { it.tagName().lowercase() == "summary" }
    return DetailsParts(summary, childNodes().filter { it !== summary }, hasAttr("open"))
}

internal fun Element.singleBlockImageSrc(): String? {
    if (tagName().lowercase() == "img") return attr("src").trim().takeIf { it.isNotEmpty() }
    val images = childNodes().filterIsInstance<Element>().filter { it.tagName().lowercase() == "img" }
    if (images.size != 1 || childNodes().any { child ->
        when (child) {
            is TextNode -> child.text().isNotBlank()
            is Element -> child.tagName().lowercase() != "img"
            else -> false
        }
    }) return null
    return images.single().attr("src").trim().takeIf { it.isNotEmpty() }
}
