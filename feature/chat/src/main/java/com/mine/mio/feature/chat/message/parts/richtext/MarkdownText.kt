package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.LocalAboveViewportScrollAdjust
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.LocalCacheableContent
import com.mine.mio.core.contentui.render.LocalContentViewport
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownRenderSegment
import com.mine.mio.core.contentui.render.PlainContentText
import com.mine.mio.core.contentui.render.SettledProseRunContent
import com.mine.mio.core.contentui.render.StableMarkdownBlock
import com.mine.mio.core.contentui.render.StableMarkdownBlockContent
import com.mine.mio.core.contentui.render.VirtualizeMinBlocks
import com.mine.mio.core.contentui.render.VirtualizedMarkdownColumn
import com.mine.mio.core.contentui.render.batchSettledMarkdownBlocks
import com.mine.mio.core.contentui.render.canBatchSettledMarkdown
import com.mine.mio.core.contentui.selection.isInlineSelectionActive
import com.mine.mio.feature.chat.pipeline.LocalContentDocumentKey
import com.mine.mio.feature.chat.message.LocalReadOrdinal
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.trackReadBlock
import dev.chrisbanes.haze.HazeState

// Markdown 块间竖距（统一唯一真相源）
internal val MarkdownBlockGap = 12.dp

// Markdown 正文/思考统一渲染器：
// Markdown 字符串 → 公式预抽取 → JetBrains Markdown AST → 不可变 DocumentBlock → 原生 Compose；
// 所有长正文与长思考统一走 FenwickHeightIndex 驱动的 VirtualizedMarkdownColumn，零分页拆缝、零 LoadMore 按钮。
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
    @Suppress("UNUSED_PARAMETER") paginate: Boolean = true,
    preparedArtifact: MarkdownArtifact? = null,
) {
    val bodyStreaming = LocalBodyStreaming.current
    ChatContentEnvironment {
        ProvideTextStyle(style.copy(color = color)) {
            if (!markdownEnabled) {
                PlainContentText(
                    text = content,
                    style = style,
                    color = color,
                    overflow = TextOverflow.Visible,
                    modifier = modifier,
                )
            } else {
                val part = LocalReadPart.current
                val prepared = preparedArtifact
                // 上游纯 Kotlin ChatPresentationPipeline 已编出 MarkdownArtifact（定稿历史 + 在飞正文同源）时直通渲染，
                // 彻底跳过组件内 ContentSession / CoroutineScope / StateFlow / 缓存加锁回写。
                val directPrepared = prepared != null
                val contentState = if (directPrepared) null else rememberChatMarkdownContent(content, latexEnabled, bodyStreaming, part, prepared)
                val artifact = if (directPrepared) prepared else contentState?.committed?.value
                val failure = contentState?.failure
                if (artifact == null) {
                    Text(
                        text = androidx.compose.ui.res.stringResource(
                            if (failure == null) com.mine.mio.core.contentui.R.string.content_loading
                            else com.mine.mio.core.contentui.R.string.content_failed,
                        ),
                        color = color,
                        style = style,
                    )
                    return@ProvideTextStyle
                }
                Column(
                    modifier = modifier,
                    verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap),
                ) {
                    val blocks = artifact.stableBlocks
                    val viewport = LocalContentViewport.current
                    val selecting = isInlineSelectionActive()
                    val onAboveViewportAdjust = LocalAboveViewportScrollAdjust.current
                    val shouldVirt = blocks.size >= VirtualizeMinBlocks && viewport != null && !selecting
                    // 挂载后经历过流式的正文原位定稿时维持逐块路径，绝不在 bodyStreaming true→false 瞬间切换合批容器导致节点重建；
                    // 仅对挂载时已定稿的历史阅读态合并连续纯文本/标题/简单列表引用，零猜高、大幅削减 Compose 子节点。
                    val docKey = LocalContentDocumentKey.current ?: part
                    val seenStreaming = remember(docKey) { BooleanArray(1) { bodyStreaming } }
                    if (bodyStreaming) seenStreaming[0] = true
                    val batchSettledProse = !shouldVirt && !seenStreaming[0] && canBatchSettledMarkdown()
                    if (shouldVirt) {
                        VirtualizedMarkdownColumn(
                            blocks = blocks,
                            visibleCount = blocks.size,
                            gap = MarkdownBlockGap,
                            viewport = viewport,
                            onAboveViewportHeightDelta = onAboveViewportAdjust,
                        ) { index, block ->
                            CompositionLocalProvider(
                                LocalCacheableContent provides (!bodyStreaming || index < artifact.frozenBlockCount),
                            ) {
                                ReadableMarkdownBlock(block, index, hazeState, htmlEnabled)
                            }
                        }
                    } else if (batchSettledProse) {
                        val segments = remember(blocks, htmlEnabled) { batchSettledMarkdownBlocks(blocks, htmlEnabled) }
                        for (segment in segments) {
                            when (segment) {
                                is MarkdownRenderSegment.ProseRun -> {
                                    key("prose:${segment.blocks.first().stableKey}:${segment.blocks.size}") {
                                        Box(Modifier.trackReadBlock(segment.startIndex)) {
                                            CompositionLocalProvider(
                                                LocalCacheableContent provides true,
                                                LocalReadOrdinal provides segment.startIndex,
                                            ) {
                                                SettledProseRunContent(
                                                    blocks = segment.blocks,
                                                    blockGap = MarkdownBlockGap,
                                                    htmlEnabled = htmlEnabled,
                                                )
                                            }
                                        }
                                    }
                                }
                                is MarkdownRenderSegment.Single -> {
                                    key(segment.block.stableKey) {
                                        CompositionLocalProvider(LocalCacheableContent provides true) {
                                            ReadableMarkdownBlock(segment.block, segment.index, hazeState, htmlEnabled)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        for (index in blocks.indices) {
                            val block = blocks[index]
                            key(block.stableKey) {
                                CompositionLocalProvider(
                                    LocalCacheableContent provides (!bodyStreaming || index < artifact.frozenBlockCount),
                                ) {
                                    ReadableMarkdownBlock(block, index, hazeState, htmlEnabled)
                                }
                            }
                        }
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
