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
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
import com.mine.mio.core.contentui.render.VirtualizedMarkdownSegmentsColumn
import com.mine.mio.core.contentui.render.batchSettledMarkdownBlocks
import com.mine.mio.core.contentui.render.canBatchSettledMarkdown
import com.mine.mio.core.contentui.render.evaluateSegmentsMetrics
import com.mine.mio.core.contentui.render.shouldEngageVirtualization
import com.mine.mio.core.contentui.render.stableSegmentKey
import com.mine.mio.core.contentui.selection.isInlineSelectionActive
import com.mine.mio.feature.chat.message.LocalReadOrdinal
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.trackReadBlock
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

// Markdown 块间竖距（统一唯一真相源）
internal val MarkdownBlockGap = 12.dp

private class VirtualizationLatch(
    val startedWhileStreaming: Boolean,
    var engaged: Boolean = false,
)

// Markdown 正文/思考统一渲染器：
// Markdown 字符串 → 公式预抽取 → JetBrains Markdown AST → 不可变 DocumentBlock → 原生 Compose；
// 定稿长消息先做超级扁平合批，再按复杂度加权 + 视口高度比（单调锁存防流式中途翻模式）进入
// FenwickHeightIndex 驱动的 VirtualizedMarkdownSegmentsColumn，零分页拆缝、零 LoadMore 按钮。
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
                    val batchSettledProse = !bodyStreaming && canBatchSettledMarkdown()
                    val segments = remember(blocks, htmlEnabled, batchSettledProse) {
                        if (batchSettledProse) {
                            batchSettledMarkdownBlocks(blocks, htmlEnabled)
                        } else {
                            blocks.mapIndexed { index, block -> MarkdownRenderSegment.Single(index, block) }
                        }
                    }

                    val latchKey = LocalContentDocumentKey.current ?: part
                    val virtLatch = remember(latchKey) { VirtualizationLatch(startedWhileStreaming = bodyStreaming) }
                    val needMetrics = viewport != null &&
                        !selecting &&
                        !virtLatch.engaged &&
                        !bodyStreaming &&
                        !virtLatch.startedWhileStreaming &&
                        blocks.size < com.mine.mio.core.contentui.render.VirtualizeMinBlocks

                    val shouldVirt = if (needMetrics) {
                        val density = LocalDensity.current
                        val configuration = LocalConfiguration.current
                        val vpBounds = Snapshot.withoutReadObservation { viewport.boundsInWindow() }
                        val viewportHeightPx = vpBounds?.height?.takeIf { it > 0f }
                            ?: with(density) { configuration.screenHeightDp.dp.toPx() }
                        val estWidthPx = vpBounds?.width?.roundToInt()?.takeIf { it > 0 }
                            ?: with(density) { configuration.screenWidthDp.dp.roundToPx() }
                        val gapPx = with(density) { MarkdownBlockGap.roundToPx() }
                        val metrics = remember(segments, estWidthPx, gapPx, density) {
                            evaluateSegmentsMetrics(segments, estWidthPx, gapPx, density)
                        }
                        shouldEngageVirtualization(
                            blockCount = blocks.size,
                            totalWeight = metrics.totalWeight,
                            estimatedTotalHeightPx = metrics.estimatedTotalHeightPx,
                            viewportHeightPx = viewportHeightPx,
                            hasViewport = true,
                            selecting = false,
                            bodyStreaming = false,
                            previouslyLatched = false,
                            startedWhileStreaming = false,
                        )
                    } else {
                        shouldEngageVirtualization(
                            blockCount = blocks.size,
                            totalWeight = 0,
                            estimatedTotalHeightPx = 0,
                            viewportHeightPx = 0f,
                            hasViewport = viewport != null,
                            selecting = selecting,
                            bodyStreaming = bodyStreaming,
                            previouslyLatched = virtLatch.engaged,
                            startedWhileStreaming = virtLatch.startedWhileStreaming,
                        )
                    }
                    if (shouldVirt && !virtLatch.engaged) {
                        virtLatch.engaged = true
                    }

                    if (shouldVirt && viewport != null) {
                        VirtualizedMarkdownSegmentsColumn(
                            segments = segments,
                            gap = MarkdownBlockGap,
                            viewport = viewport,
                            htmlEnabled = htmlEnabled,
                            onAboveViewportHeightDelta = onAboveViewportAdjust,
                        ) { segment ->
                            RenderMarkdownSegment(segment, artifact, bodyStreaming, hazeState, htmlEnabled)
                        }
                    } else {
                        for (segment in segments) {
                            key(segment.stableSegmentKey()) {
                                RenderMarkdownSegment(segment, artifact, bodyStreaming, hazeState, htmlEnabled)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderMarkdownSegment(
    segment: MarkdownRenderSegment,
    artifact: MarkdownArtifact,
    bodyStreaming: Boolean,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    when (segment) {
        is MarkdownRenderSegment.ProseRun -> {
            // Only the first chunk of a split container tracks read-position so tail chunks never overwrite chunk 0.
            val trackModifier = if (segment.chunkIndex == 0) Modifier.trackReadBlock(segment.startIndex) else Modifier
            Box(trackModifier) {
                CompositionLocalProvider(
                    LocalCacheableContent provides true,
                    LocalReadOrdinal provides segment.startIndex,
                ) {
                    SettledProseRunContent(
                        segment = segment,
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
