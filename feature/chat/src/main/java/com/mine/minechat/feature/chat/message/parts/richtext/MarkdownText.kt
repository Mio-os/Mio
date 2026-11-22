package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.mine.minechat.core.designsystem.theme.CustomTextFonts
import com.mine.minechat.feature.chat.message.LocalBodyPaging
import com.mine.minechat.feature.chat.message.LocalReadBodySlice
import com.mine.minechat.feature.chat.message.ReadSlice
import com.mine.minechat.feature.chat.message.LocalReadPart
import com.mine.minechat.feature.chat.message.ReadPart
import com.mine.minechat.feature.chat.message.LocalReadOrdinal
import com.mine.minechat.feature.chat.message.inlineSelectionText
import com.mine.minechat.feature.chat.message.trackReadBlock
import com.mine.minechat.feature.chat.message.parts.LocalBodyStreaming
import com.mine.minechat.feature.chat.message.parts.LocalFinishingReply
import com.mine.minechat.feature.chat.message.parts.LocalFullReplyBody
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichBlockOrdinals
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.conflate
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// Markdown 正文渲染：Markdown 字符串 → 公式抽取 → JetBrains Markdown → jsoup DOM → 自绘 Compose；覆盖标题/列表/引用/代码块/公式/图片/表格。
// 完整正文首帧取解析产物，流式增量后台合并；解析产物共享 MarkdownParseCache。
private const val AllBodyPages = 0
private const val UncachedBodyPreviewChars = 1024
internal const val BodyBlocksPerFrame = 4
internal val LocalHistoryMarkdown = staticCompositionLocalOf { false }
internal val LocalBodyFonts = compositionLocalOf { CustomTextFonts.System }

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
    paginate: Boolean = true,
) {
    val bodyStreaming = LocalBodyStreaming.current
    val finishing = LocalFinishingReply.current
    val fullReplyBody = LocalFullReplyBody.current
    val inChatList = LocalBodyPaging.current != null
    val parseInBackground = inChatList && LocalHistoryMarkdown.current
    ProvideTextStyle(style.copy(color = color)) {
        if (!markdownEnabled) {
            // Markdown 渲染关闭：整段退化为纯文本（不解析，公式/粗体/列表/代码块一律按原文换行显示）
            PlainMarkdownText(
                text = content,
                style = style,
                color = color,
                overflow = TextOverflow.Visible,
                modifier = modifier,
            )
        } else {
            val part = LocalReadPart.current
            val slice = LocalReadBodySlice.current?.takeIf { it.section == ReadSlice.Body && part?.part == it.part }
            val artifact = slice?.artifact ?: LocalPreparedMarkdown.current?.artifact(part?.part, content, latexEnabled)
                ?: rememberMarkdownArtifact(content, latexEnabled, bodyStreaming, parseInBackground, finishing, part)
            if (artifact == null) {
                val text = if (paginate && !bodyStreaming) content.take(UncachedBodyPreviewChars) else content
                if (slice == null || slice.range.first == 0) {
                    PlainMarkdownText(text = text, color = color, style = style, modifier = modifier)
                }
                return@ProvideTextStyle
            }
            // #40 HTML 空白语义：块距全走样式（12dp ≈ 半行高），空白行字符不再供给间距；纯空白节点不产出组合件。
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap)) {
                CompositionLocalProvider(
                    LocalRichBlockOrdinals provides artifact.preOrdinals,
                    LocalRichNodeIndex provides artifact.nodeIndex,
                    LocalMarkdownArtifact provides artifact,
                ) {
                    val blocks = artifact.blocks
                    if (slice != null) {
                        RestoredMarkdownSection(artifact, slice, hazeState, htmlEnabled)
                        return@CompositionLocalProvider
                    }
                    // 保存已铺开的范围，包括曾在流式期间完整显示的正文。
                    var pages by rememberSaveable { mutableIntStateOf(if (bodyStreaming) AllBodyPages else 1) }
                    if (bodyStreaming && pages != AllBodyPages) {
                        SideEffect { pages = AllBodyPages }
                    }
                    val usePages = paginate && !bodyStreaming && !fullReplyBody && pages != AllBodyPages
                    val requestedEnd = if (usePages &&
                        artifact.blockPrefixChars.isNotEmpty()
                    ) {
                        bodyVisibleEnd(artifact.blockPrefixChars, pages)
                    } else {
                        blocks.size
                    }
                    val stagePages = inChatList && part != null && usePages
                    val visibleEnd = if (stagePages) stagedBodyEnd(artifact, requestedEnd) else requestedEnd
                    for (index in 0 until visibleEnd) {
                        ReadableMarkdownBlock(artifact.stableBlocks[index], index, hazeState, htmlEnabled)
                    }
                    if (visibleEnd < blocks.size) {
                        BodyLoadMoreRow(
                            remainingBlocks = blocks.size - visibleEnd,
                            autoPrefetch = part != null && visibleEnd == requestedEnd,
                            onLoad = { if (visibleEnd == requestedEnd) pages += 1 },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReadableMarkdownBlock(
    block: StableMarkdownBlock,
    index: Int,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    val marker = Modifier.trackReadBlock(index)
    if (marker === Modifier) {
        StableMarkdownBlockContent(block, hazeState, htmlEnabled)
    } else {
        Box(marker) {
            CompositionLocalProvider(LocalReadOrdinal provides index) {
                StableMarkdownBlockContent(block, hazeState, htmlEnabled)
            }
        }
    }
}

@Composable
private fun StableMarkdownBlockContent(
    block: StableMarkdownBlock,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    val element = block.node as? Element
    if (element != null) {
        when (element.tagName().lowercase()) {
            "pre" -> {
                MarkdownCodeBlockElement(element, hazeState, block.codeSource, block.preOrdinal)
                return
            }
            "table" -> {
                MarkdownTable(element, block.formulas, precomputedModel = block.tableModel)
                return
            }
        }
    }
    MarkdownBlock(block.node, block.formulas, hazeState, htmlEnabled)
}

@Composable
private fun stagedBodyEnd(artifact: MarkdownArtifact, requested: Int): Int {
    var visible by remember(artifact) { mutableIntStateOf(requested) }
    LaunchedEffect(artifact, requested) {
        while (visible < requested) {
            withFrameNanos { }
            visible = (visible + BodyBlocksPerFrame).coerceAtMost(requested)
        }
    }
    return visible.coerceAtMost(requested)
}

// 历史列表首绑读缓存，未命中时后台解析；流式中间稿不回写共享 LRU，收尾定稿原位转正入库防闪烁。
@Composable
private fun rememberMarkdownArtifact(
    content: String,
    latex: Boolean,
    streaming: Boolean,
    parseInBackground: Boolean,
    finishing: Boolean,
    part: ReadPart?,
): MarkdownArtifact? {
    val previous = remember(part, latex) { PresentedStreamArtifact(latex) }
    if (!streaming) {
        val settled = remember(previous, content) {
            previous.get(content)?.also { MarkdownParseCache.put(content, latex, it) }
        }
        if (!parseInBackground) return remember(content, latex) { settled ?: parseToArtifactCached(content, latex) }
        var cached by remember(content, latex) { mutableStateOf(settled ?: MarkdownParseCache.get(content, latex)) }
        LaunchedEffect(content, latex) {
            if (cached == null) cached = loadMarkdownArtifact(content, latex)
        }
        return cached
    }
    var loaded by remember(previous) {
        val initial = previous.get(content) ?: if (parseInBackground) {
            MarkdownParseCache.get(content, latex)
        } else {
            parseToArtifactCached(content, latex, cacheResult = false)
        }
        mutableStateOf(initial?.also { previous.set(content, it) })
    }
    if (part != null) DisposableEffect(previous) {
        previous.mount(part)
        onDispose { previous.unmount(part) }
    }
    val latestContent by rememberUpdatedState(content)
    LaunchedEffect(previous, finishing) {
        if (finishing) return@LaunchedEffect
        snapshotFlow { latestContent }.conflate().collect { text ->
            loaded = previous.get(text) ?: loadMarkdownArtifact(text, latex, cacheResult = false)
                .also { previous.set(text, it) }
        }
    }
    return loaded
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
            if (text.isNotEmpty()) PlainMarkdownText(text)
        }

        is Element -> MarkdownTagBlock(node, formulas, hazeState, htmlEnabled)
    }
}

@Composable
private fun PlainMarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = androidx.compose.material3.LocalTextStyle.current,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val fonts = LocalBodyFonts.current
    val styled = if (fonts === CustomTextFonts.System) null else fonts.rememberText(text)
    val selection = if (styled == null) inlineSelectionText(text) else inlineSelectionText(styled)
    val annotated = selection?.text ?: styled
    if (annotated == null) {
        Text(text, modifier, color = color, style = style, overflow = overflow)
    } else {
        Text(annotated, modifier.then(selection?.modifier ?: Modifier), color = color,
            style = style, overflow = overflow, onTextLayout = selection?.onTextLayout ?: {})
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
