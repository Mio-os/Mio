package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.minechat.feature.chat.message.parts.LocalBodyStreaming
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichBlockOrdinals
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.conflate
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// Markdown 正文渲染：Markdown 字符串 → 公式抽取 → JetBrains Markdown → jsoup DOM → 自绘 Compose；覆盖标题/列表/引用/代码块/公式/图片/表格。
// htmlEnabled 时额外渲染原生 HTML 标签白名单；解析在 Default 异步做、产物走 MarkdownParseCache 组合外缓存；本文件只留入口 + 块级分派。
@Composable
fun MarkdownText(
    content: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    hazeState: HazeState? = null,
    markdownEnabled: Boolean = true,
    latexEnabled: Boolean = true,
    htmlEnabled: Boolean = false,
) {
    val bodyStreaming = LocalBodyStreaming.current
    ProvideTextStyle(style.copy(color = color)) {
        if (!markdownEnabled) {
            // Markdown 渲染关闭：整段退化为纯文本（不解析，公式/粗体/列表/代码块一律按原文换行显示）
            Text(
                text = content,
                style = style,
                color = color,
                softWrap = true,
                overflow = TextOverflow.Visible,
                modifier = modifier,
            )
        } else {
            // 流式实例即使生成结束也保持全展开，避免尾部突然缩回。
            val paginationAllowed = remember { !bodyStreaming }
            val artifact = rememberMarkdownArtifact(content, latexEnabled, bodyStreaming)
            // #40 HTML 空白语义：块距全走样式（12dp ≈ 半行高），空白行字符不再供给间距；纯空白节点不产出组合件。
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (artifact == null) {
                    Text(" ", style = style)
                    return@Column
                }
                CompositionLocalProvider(
                    LocalRichBlockOrdinals provides artifact.preOrdinals,
                    LocalRichNodeIndex provides artifact.nodeIndex,
                    LocalMarkdownArtifact provides artifact,
                ) {
                    val blocks = artifact.blocks
                    var pages by rememberSaveable { mutableIntStateOf(1) }
                    val paginationEnabled = paginationAllowed && artifact.blockPrefixChars.isNotEmpty()
                    val visibleEnd = if (paginationEnabled) {
                        bodyVisibleEnd(artifact.blockPrefixChars, pages)
                    } else {
                        blocks.size
                    }
                    blocks.subList(0, visibleEnd).forEach { node ->
                        MarkdownBlock(node, artifact.parsed.formulas, hazeState, htmlEnabled)
                    }
                    if (paginationEnabled && visibleEnd < blocks.size) {
                        BodyLoadMoreRow(
                            remainingBlocks = blocks.size - visibleEnd,
                            onLoad = { pages += 1 },
                        )
                    }
                }
            }
        }
    }
}

// 冷绑定只查缓存。流式保留当前画面，后台完成一版后继续读最新输入，避免连续取消造成停字。
@Composable
private fun rememberMarkdownArtifact(content: String, latex: Boolean, streaming: Boolean): MarkdownArtifact? {
    var loaded by remember { mutableStateOf(MarkdownParseCache.get(content, latex)) }
    if (streaming) {
        val latestContent by rememberUpdatedState(content)
        LaunchedEffect(latex) {
            snapshotFlow { latestContent }.conflate().collect { text ->
                loaded = loadMarkdownArtifact(text, latex)
            }
        }
        return loaded
    }
    val cached = remember(content, latex) { MarkdownParseCache.get(content, latex) }
    LaunchedEffect(content, latex) {
        loaded = cached ?: loadMarkdownArtifact(content, latex)
    }
    return cached ?: loaded
}

// 块级分派薄壳：文本节点直出；元素节点交 MarkdownTagBlock（单图检测 + 块级 style 继承 + 标签分派，见 MarkdownBlocks.kt）。
@Composable
internal fun MarkdownBlock(
    node: Node,
    formulas: List<String>,
    hazeState: HazeState?,
    htmlEnabled: Boolean = false,
) {
    when (node) {
        is TextNode -> {
            // HTML 空白语义：块级文本行 = collapseText + trim 边缘（空白节点不渲染），行内换行保真。
            val text = HtmlWhitespace.collapseText(node.wholeText).trim()
            if (text.isNotEmpty()) Text(text = text)
        }

        is Element -> MarkdownTagBlock(node, formulas, hazeState, htmlEnabled)
    }
}

// 块级单图检测：元素本身是 img、或块容器内只有一张 img（允许空白文本）→ 返回其 src，否则 null。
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
