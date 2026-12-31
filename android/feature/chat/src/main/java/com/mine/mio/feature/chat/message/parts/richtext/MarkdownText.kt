package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.LocalCacheableContent
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownRenderSegment
import com.mine.mio.core.contentui.render.PlainContentText
import com.mine.mio.core.contentui.render.SettledProseRunContent
import com.mine.mio.core.contentui.render.StableMarkdownBlock
import com.mine.mio.core.contentui.render.StableMarkdownBlockContent
import com.mine.mio.core.contentui.render.batchSettledMarkdownBlocks
import com.mine.mio.core.contentui.render.canBatchSettledMarkdown
import com.mine.mio.core.contentui.render.stableSegmentKey
import com.mine.mio.core.contentui.selection.isInlineSelectionActive
import com.mine.mio.feature.chat.message.LocalReadPart
import dev.chrisbanes.haze.HazeState

// Markdown 块间竖距（统一唯一真相源）
internal val MarkdownBlockGap = 12.dp

// Markdown 正文/思考统一渲染器：
// Markdown 字符串 → 公式预抽取 → JetBrains Markdown AST → 不可变 DocumentBlock → 原生 Compose；
// 长正文已在外层 LazyColumn 按段落切片拍平，组件内零二次虚拟化、零高度估算、零漂移。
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
                val directPrepared = preparedArtifact != null
                val contentState = if (directPrepared) {
                    null
                } else {
                    rememberChatMarkdownContent(content, latexEnabled, bodyStreaming, part, preparedArtifact)
                }
                val artifact = if (directPrepared) preparedArtifact else contentState?.committed?.value
                val failure = contentState?.failure
                if (artifact == null) {
                    Text(
                        text = stringResource(
                            if (failure == null) com.mine.mio.core.contentui.R.string.content_loading
                            else com.mine.mio.core.contentui.R.string.content_failed,
                        ),
                        color = color,
                        style = style,
                    )
                    return@ProvideTextStyle
                }
                val blocks = artifact.stableBlocks
                val batchSettledProse = !bodyStreaming && canBatchSettledMarkdown()
                val segments = if (batchSettledProse) {
                    remember(blocks, htmlEnabled) { batchSettledMarkdownBlocks(blocks, htmlEnabled) }
                } else {
                    null
                }
                Column(
                    modifier = modifier,
                    verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap),
                ) {
                    val count = segments?.size ?: blocks.size
                    for (i in 0 until count) {
                        val segment = segments?.get(i)
                        val keyStr = segment?.stableSegmentKey() ?: blocks[i].stableKey
                        key(keyStr) {
                            if (segment is MarkdownRenderSegment.ProseRun) {
                                RenderProseRunSegment(segment, hazeState, htmlEnabled)
                            } else {
                                val block = (segment as? MarkdownRenderSegment.Single)?.block ?: blocks[i]
                                val blockIndex = (segment as? MarkdownRenderSegment.Single)?.index ?: i
                                CompositionLocalProvider(
                                    LocalCacheableContent provides (!bodyStreaming || blockIndex < artifact.frozenBlockCount),
                                ) {
                                    StableMarkdownBlockContent(block, hazeState, htmlEnabled)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// 供外层 LazyColumn 拍平长正文切片直接渲染单个预分批 MarkdownRenderSegment（零二次解析 / 零嵌套虚拟化）。
@Composable
internal fun MarkdownSegmentSliceContent(
    segment: MarkdownRenderSegment,
    artifact: MarkdownArtifact,
    bodyStreaming: Boolean,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    hazeState: HazeState? = null,
    htmlEnabled: Boolean = false,
) {
    ChatContentEnvironment {
        ProvideTextStyle(style.copy(color = color)) {
            Column(modifier = modifier) {
                RenderMarkdownSegment(segment, artifact, bodyStreaming, hazeState, htmlEnabled)
            }
        }
    }
}

// 供外层 LazyColumn 渲染长流式正文尾部未定稿块组。
@Composable
internal fun MarkdownBlocksSliceContent(
    blocks: List<StableMarkdownBlock>,
    startIndex: Int,
    artifact: MarkdownArtifact,
    bodyStreaming: Boolean,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    hazeState: HazeState? = null,
    htmlEnabled: Boolean = false,
) {
    ChatContentEnvironment {
        ProvideTextStyle(style.copy(color = color)) {
            Column(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap),
            ) {
                blocks.forEachIndexed { offset, block ->
                    val index = startIndex + offset
                    key(block.stableKey) {
                        CompositionLocalProvider(
                            LocalCacheableContent provides (!bodyStreaming || index < artifact.frozenBlockCount),
                        ) {
                            StableMarkdownBlockContent(block, hazeState, htmlEnabled)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderProseRunSegment(
    segment: MarkdownRenderSegment.ProseRun,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    if (isInlineSelectionActive()) {
        Column(verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap)) {
            for (block in segment.blocks) {
                key(block.stableKey) {
                    StableMarkdownBlockContent(block, hazeState, htmlEnabled)
                }
            }
        }
    } else {
        CompositionLocalProvider(LocalCacheableContent provides true) {
            SettledProseRunContent(
                segment = segment,
                blockGap = MarkdownBlockGap,
                htmlEnabled = htmlEnabled,
            )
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
        is MarkdownRenderSegment.ProseRun -> RenderProseRunSegment(segment, hazeState, htmlEnabled)
        is MarkdownRenderSegment.Single -> {
            val block = segment.block
            val index = segment.index
            CompositionLocalProvider(
                LocalCacheableContent provides (!bodyStreaming || index < artifact.frozenBlockCount),
            ) {
                StableMarkdownBlockContent(block, hazeState, htmlEnabled)
            }
        }
    }
}
