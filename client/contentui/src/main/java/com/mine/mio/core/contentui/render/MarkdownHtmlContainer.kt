package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import dev.chrisbanes.haze.HazeState
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

// 原生 HTML 块容器：供 HtmlContextAdapter 判定容器/单图标签集，并渲染 DocumentBlock.StyledContainer。

// 列表项内可独立成块的标签（供 HtmlDispatchBlockTags 与 HtmlContextAdapter 共用）
internal val ListBlockTags = setOf("p", "pre", "blockquote", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "details")

// 原生 HTML 块级容器标签
internal val HtmlContainerTags = setOf(
    "div", "section", "article", "main", "aside", "header", "footer", "figure", "figcaption",
)

// 可独立成块的标签全集：容器混排分派与未知标签兜底判定（[hasBlockChildren]）共用
internal val HtmlDispatchBlockTags = ListBlockTags + HtmlContainerTags + setOf("center", "ul", "ol", "table", "svg")

// 未知自定义标签兜底判定：含块级子元素 → 须改走容器分派，防嵌套块级标签被行内化剥壳。
fun Element.hasBlockChildren(): Boolean =
    children().any { it.tagName().lowercase() in HtmlDispatchBlockTags }

// 块级单图检测（供 HtmlContextAdapter 使用）：元素本身是 img、或块容器内只有一张 img（允许空白文本）→ 返回其 src，否则 null。
internal fun Element.singleBlockImageSrc(): String? {
    if (tagName().lowercase() == "img") return attr("src").trim().takeIf { it.isNotEmpty() }
    val imgChildren = childNodes().filterIsInstance<Element>().filter { it.tagName().lowercase() == "img" }
    if (imgChildren.size != 1) return null
    val hasOtherContent = childNodes().any { child ->
        when (child) {
            is TextNode -> child.text().isNotBlank()
            is Element -> child.tagName().lowercase() != "img"
            else -> false
        }
    }
    if (hasOtherContent) return null
    return imgChildren.first().attr("src").trim().takeIf { it.isNotEmpty() }
}

// 原生 HTML 块容器（div/section/… 及含块级子元素的自定义标签）：直接消费 DocumentBlock.StyledContainer。
@Composable
fun HtmlBlockContainer(
    block: DocumentBlock.StyledContainer,
    hazeState: HazeState?,
    htmlEnabled: Boolean = true,
) {
    val colorScheme = MaterialTheme.colorScheme
    val inheritedStyle = if (htmlEnabled && block.style != null && !block.style.isEmpty) {
        block.style.toComposeSpanStyle(colorScheme, colorScheme.surface.luminance())
    } else null
    val content: @Composable () -> Unit = {
        val align = if (htmlEnabled) block.textAlign else null
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ForEachKeyedBlock(block.children) { child ->
                val alignedChild = if (align != null && child is DocumentBlock.Paragraph && child.textAlign == null) {
                    child.copy(textAlign = align)
                } else {
                    child
                }
                MarkdownDocumentBlock(alignedChild, hazeState, htmlEnabled)
            }
        }
    }
    if (inheritedStyle != null) {
        ProvideTextStyle(LocalTextStyle.current.merge(inheritedStyle), content)
    } else {
        content()
    }
}
