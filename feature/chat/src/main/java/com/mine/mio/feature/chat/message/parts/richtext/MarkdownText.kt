package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.component.ReportExpansionReady
import com.mine.mio.core.contentui.render.LocalAboveViewportScrollAdjust
import com.mine.mio.core.contentui.render.LocalContentViewport
import com.mine.mio.core.contentui.render.StableMarkdownBlockContent
import com.mine.mio.core.contentui.render.PlainContentText
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.StableMarkdownBlock
import com.mine.mio.core.contentui.render.VirtualizeMinBlocks
import com.mine.mio.core.contentui.render.VirtualizedMarkdownColumn
import com.mine.mio.core.contentui.render.bodyVisibleEnd
import com.mine.mio.core.contentui.selection.isInlineSelectionActive
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.mine.mio.feature.chat.message.LocalBodyPaging
import com.mine.mio.feature.chat.message.LocalContentDocumentKey
import com.mine.mio.feature.chat.message.LocalReadBodySlice
import com.mine.mio.feature.chat.message.LocalReadOrdinal
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.ReadSlice
import com.mine.mio.core.contentui.delivery.LocalTextDelivering
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.LocalFullReplyBody
import com.mine.mio.feature.chat.message.reportRecoveryText
import com.mine.mio.feature.chat.message.reportRecoveryContent
import com.mine.mio.feature.chat.message.trackReadBlock
import dev.chrisbanes.haze.HazeState

// Markdown 正文渲染：Markdown 字符串 → 公式预抽取 → JetBrains Markdown AST → 不可变 DocumentBlock → 原生 Compose；
// 仅原生 HTML 上下文在编译期经 HtmlContextAdapter → Jsoup 收口为同一 DocumentBlock，普通正文零 HTML/Jsoup 往返。
private const val AllBodyPages = 0
internal const val BodyBlocksPerFrame = 4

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
    // 只要后端仍在流式或前端打字机仍在排空（shown < text），编译态严格保持流式（sourceFinished=false），
    // 消除 Settled 抢跑引发的 ContentSession epoch 颠簸丢编译与残缺前缀缓存污染。
    val bodyStreaming = LocalBodyStreaming.current || LocalTextDelivering.current
    val fullReplyBody = LocalFullReplyBody.current
    val inChatList = LocalBodyPaging.current != null
    ChatContentEnvironment {
        ProvideTextStyle(style.copy(color = color)) {
            if (!markdownEnabled) {
                PlainContentText(
                    text = content,
                    style = style,
                    color = color,
                    overflow = TextOverflow.Visible,
                    modifier = modifier.reportRecoveryText(content),
                )
            } else {
                val part = LocalReadPart.current
                val slice = LocalReadBodySlice.current?.takeIf { it.section == ReadSlice.Body && part?.part == it.part }
                val prepared = slice?.artifact ?: LocalPreparedMarkdown.current?.artifact(part?.part, content, latexEnabled)
                val contentState = rememberChatMarkdownContent(content, latexEnabled, bodyStreaming, part, prepared)
                val artifact = contentState.committed?.value
                ReportExpansionReady(
                    identity = LocalContentDocumentKey.current ?: part ?: "markdown",
                    ready = artifact != null || contentState.failure != null,
                )
                if (artifact == null) {
                    if (slice == null || slice.range.first == 0) {
                        Text(text = androidx.compose.ui.res.stringResource(if (contentState.failure == null) com.mine.mio.core.contentui.R.string.content_loading
                                else com.mine.mio.core.contentui.R.string.content_failed),
                            color = color, style = style)
                    }
                    return@ProvideTextStyle
                }
                Column(
                    modifier = modifier.reportRecoveryContent(contentState.committed),
                    verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap),
                ) {
                    val blocks = artifact.stableBlocks
                    if (slice != null) {
                        RestoredMarkdownSection(artifact, slice, hazeState, htmlEnabled)
                        return@Column
                    }
                    var pages by rememberSaveable { mutableIntStateOf(if (bodyStreaming) AllBodyPages else 1) }
                    if (bodyStreaming && pages != AllBodyPages) {
                        SideEffect { pages = AllBodyPages }
                    }
                    val usePages = paginate && !bodyStreaming && !fullReplyBody && pages != AllBodyPages
                    val requestedEnd = if (usePages && artifact.blockPrefixChars.isNotEmpty()) {
                        bodyVisibleEnd(artifact.blockPrefixChars, pages)
                    } else {
                        blocks.size
                    }
                    val stagePages = inChatList && part != null && usePages
                    val visibleEnd = if (stagePages) stagedBodyEnd(artifact, requestedEnd) else requestedEnd
                    val viewport = LocalContentViewport.current
                    val selecting = isInlineSelectionActive()
                    val onAboveViewportAdjust = LocalAboveViewportScrollAdjust.current
                    if (visibleEnd >= VirtualizeMinBlocks && viewport != null && !selecting) {
                        VirtualizedMarkdownColumn(
                            blocks = blocks,
                            visibleCount = visibleEnd,
                            gap = MarkdownBlockGap,
                            viewport = viewport,
                            onAboveViewportHeightDelta = onAboveViewportAdjust,
                        ) { index, block ->
                            CompositionLocalProvider(com.mine.mio.core.contentui.render.LocalCacheableContent provides
                                (!bodyStreaming || index < artifact.frozenBlockCount)) {
                                ReadableMarkdownBlock(block, index, hazeState, htmlEnabled)
                            }
                        }
                    } else {
                        for (index in 0 until visibleEnd) {
                            val block = blocks[index]
                            key(block.stableKey) {
                                CompositionLocalProvider(com.mine.mio.core.contentui.render.LocalCacheableContent provides
                                    (!bodyStreaming || index < artifact.frozenBlockCount)) {
                                    ReadableMarkdownBlock(block, index, hazeState, htmlEnabled)
                                }
                            }
                        }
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
    // 始终保持同一外层 Box + LocalReadOrdinal 组合结构，避免流式→定稿切分支导致全块销毁重建。
    val marker = Modifier.trackReadBlock(index)
    Box(marker) {
        CompositionLocalProvider(LocalReadOrdinal provides index) {
            StableMarkdownBlockContent(block, hazeState, htmlEnabled)
        }
    }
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
