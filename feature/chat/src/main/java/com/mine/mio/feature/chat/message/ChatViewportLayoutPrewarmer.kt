package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import com.mine.mio.core.contentui.render.ContentViewport
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.rememberMarkdownViewportPrewarmer
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.feature.chat.message.parts.richtext.ChatContentEnvironment
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

private const val ForwardPrewarmMessageWindow = 4
private const val BackwardPrewarmMessageWindow = 2

/**
 * 列表级全路径离屏排版预热器：
 * 监听 [LazyListState] 可见消息范围与滚动方向，将前方即将滚入视口的已定稿 [PreparedMessage]
 * （无论单条是否触发内部 `VirtualizedMarkdownColumn`）提前送往后台线程池预热段落、代码块与表格排版，
 * 消除多 Item 拆分后跨屏消息首次入屏的主线程冷测量尖峰。
 */
@Composable
internal fun ChatViewportLayoutPrewarmer(
    listState: LazyListState,
    viewport: ContentViewport,
    messages: List<ChatMessage>,
    preparedMessages: Map<String, PreparedMessage>,
    generating: Boolean,
    markdownEnabled: Boolean,
    htmlEnabled: Boolean,
) {
    if (!markdownEnabled || messages.isEmpty()) return
    val density = LocalDensity.current
    // 与 LazyColumn 左右 contentPadding (spacingL) + 气泡水平内边距 (spacingM) 逐边单独 roundToPx 严格一致，
    // 防止 420dpi / 300dpi / 540dpi 密度下出现 1px 误差导致 ParagraphLayoutKey / TableLayoutKey 缓存未命中。
    val horizontalInsetPx = with(density) { Dimens.spacingL.roundToPx() * 2 + Dimens.spacingM.roundToPx() * 2 }
    val latestMessages = rememberUpdatedState(messages)
    val latestPrepared = rememberUpdatedState(preparedMessages)
    val latestGenerating = rememberUpdatedState(generating)

    ChatContentEnvironment {
        ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)) {
            CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            ) {
                val prewarmer = rememberMarkdownViewportPrewarmer(htmlEnabled = htmlEnabled)
                LaunchedEffect(listState, viewport, prewarmer, horizontalInsetPx, markdownEnabled) {
                    snapshotFlow {
                        val info = listState.layoutInfo
                        val visible = info.visibleItemsInfo
                        val first = visible.firstOrNull()?.index ?: listState.firstVisibleItemIndex
                        val last = visible.lastOrNull()?.index ?: first
                        val vpWidth = info.viewportSize.width.takeIf { it > 0 }
                            ?: viewport.boundsInWindow()?.width?.roundToInt()
                            ?: 0
                        ViewportPrewarmCursor(
                            firstIndex = first,
                            lastIndex = last,
                            scrollDirection = viewport.scrollDirection,
                            viewportWidthPx = vpWidth,
                            messageCount = latestMessages.value.size,
                            preparedCount = latestPrepared.value.size,
                            generating = latestGenerating.value,
                        )
                    }
                        .distinctUntilChanged()
                        .collectLatest { cursor ->
                            val innerWidthPx = (cursor.viewportWidthPx - horizontalInsetPx).coerceAtLeast(120)
                            val msgs = latestMessages.value
                            val prepMap = latestPrepared.value
                            val isGenerating = cursor.generating
                            if (msgs.isEmpty() || prepMap.isEmpty() || cursor.viewportWidthPx <= 0) return@collectLatest
                            val candidateIndices = collectUpcomingMessageIndices(
                                totalCount = msgs.size,
                                firstVisible = cursor.firstIndex.coerceIn(0, msgs.lastIndex),
                                lastVisible = cursor.lastIndex.coerceIn(0, msgs.lastIndex),
                                scrollDirection = cursor.scrollDirection,
                            )
                            if (candidateIndices.isEmpty()) return@collectLatest
                            val artifacts = ArrayList<MarkdownArtifact>(candidateIndices.size * 2)
                            for (idx in candidateIndices) {
                                if (isGenerating && idx == msgs.lastIndex) continue
                                val msg = msgs.getOrNull(idx) ?: continue
                                // 仅预热助手主正文块（Text）：用户气泡使用 userBubbleContentColor/onPrimary 配色，
                                // Summary 默认收起且缩进更窄，Thinking 渲染在独立抽屉中，跳过以避免缓存键失配挤占 LRU。
                                if (msg.role != ChatRole.Assistant) continue
                                val prep = prepMap[msg.id]
                                    ?.takeIf { it.matchesDisplay(msg, markdownEnabled) }
                                    ?: continue
                                if (prep.artifacts.isEmpty()) continue
                                for ((partIdx, artifact) in prep.artifacts) {
                                    if (prep.parts.getOrNull(partIdx) is ChatMessagePart.Text) {
                                        artifacts.add(artifact)
                                    }
                                }
                            }
                            if (artifacts.isNotEmpty()) {
                                prewarmer.scheduleArtifacts(
                                    artifacts = artifacts,
                                    widthPx = innerWidthPx,
                                )
                            }
                        }
                }
            }
        }
    }
}

private data class ViewportPrewarmCursor(
    val firstIndex: Int,
    val lastIndex: Int,
    val scrollDirection: Int,
    val viewportWidthPx: Int,
    val messageCount: Int,
    val preparedCount: Int,
    val generating: Boolean,
)

internal fun collectUpcomingMessageIndices(
    totalCount: Int,
    firstVisible: Int,
    lastVisible: Int,
    scrollDirection: Int,
): IntArray {
    if (totalCount <= 0) return IntArray(0)
    val out = ArrayList<Int>(ForwardPrewarmMessageWindow + BackwardPrewarmMessageWindow)
    fun addDownward(count: Int) {
        val end = (lastVisible + count).coerceAtMost(totalCount - 1)
        for (i in (lastVisible + 1)..end) out.add(i)
    }
    fun addUpward(count: Int) {
        val start = (firstVisible - count).coerceAtLeast(0)
        for (i in (firstVisible - 1) downTo start) out.add(i)
    }
    if (scrollDirection < 0) {
        addUpward(ForwardPrewarmMessageWindow)
        addDownward(BackwardPrewarmMessageWindow)
    } else {
        addDownward(ForwardPrewarmMessageWindow)
        addUpward(BackwardPrewarmMessageWindow)
    }
    return out.toIntArray()
}
