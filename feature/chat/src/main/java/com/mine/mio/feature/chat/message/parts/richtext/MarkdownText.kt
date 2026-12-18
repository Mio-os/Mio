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
                    // 流式期间保持逐块路径避免逐 token 重分批；定稿且非选字态时切回按 5 段切片的定稿合批，
                    // 避免流式结束后永久锁死在 20+ 个未合批 ReadableMarkdownBlock 上。
                    val batchSettledProse = !shouldVirt && !bodyStreaming && canBatchSettledMarkdown()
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
                    } else {
                        // 统一在单个 for + key(segmentKey) 循环内输出 Single 与 ProseRun：
                        // 流式→定稿切合批时，表格/代码块/公式等 Single 块按 stableKey 原位复用，零销毁重建闪烁，
                        // 同时连续纯文本段自动压实为 5 段切片的 SettledProseRunContent。
                        val segments = remember(blocks, htmlEnabled, batchSettledProse) {
                            if (batchSettledProse) {
                                batchSettledMarkdownBlocks(blocks, htmlEnabled)
                            } else {
                                blocks.mapIndexed { index, block -> MarkdownRenderSegment.Single(index, block) }
                            }
                        }
                        for (segment in segments) {
                            val segmentKey: Any = when (segment) {
                                is MarkdownRenderSegment.ProseRun ->
                                    "prose:${segment.blocks.first().stableKey}:${segment.blocks.size}"
                                is MarkdownRenderSegment.Single -> segment.block.stableKey
                            }
                            key(segmentKey) {
                                when (segment) {
                                    is MarkdownRenderSegment.ProseRun -> {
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
                                    is MarkdownRenderSegment.Single -> {
                                        val block = segment.block
                                        val index = segment.index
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
