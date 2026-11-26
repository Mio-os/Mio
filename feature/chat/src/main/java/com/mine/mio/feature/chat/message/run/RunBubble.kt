package com.mine.mio.feature.chat.message.run

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.CanonicalSelectionDocument
import com.mine.mio.feature.chat.message.LocalStreamForeground
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.copyTextToClipboard
import com.mine.mio.feature.chat.message.copyableText
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.hasCopyableText
import com.mine.mio.feature.chat.message.parts.respectMessageSurface

private val BubbleCornerShape = RoundedCornerShape(16.dp)
private val BubbleHeaderGap = 8.dp
private val AssistantBodyVerticalPadding = 10.dp

/**
 * 完整 Agent Run 气泡：一个 Run = 一个真实原生 Surface，无碎行拼底板、无整泡离屏合成。
 * 默认展开；用户点击头部折叠键将整轮过程+正文+交付物收为单条状态摘要，并释放内部详情组合。
 */
@Composable
internal fun RunBubble(
    run: ConversationItem.AgentRun,
    sessionId: String,
    rawMessages: Map<String, ChatMessage>,
    documents: Map<DocumentId, ChatDocument>,
    liveReleasedTexts: Map<DocumentId, String>,
    canonicalSelection: Map<DocumentId, CanonicalSelectionDocument>,
    selectionBodies: Map<String, MessageSelectionBody>,
    collapseState: RunCollapseState,
    config: MessageDisplayConfig,
    actions: RunMessageActions,
    streaming: Boolean,
    readOnly: Boolean,
    ttsPhase: TtsPlaybackPhase?,
    onListen: ((String) -> Unit)?,
    onRunPlaced: (List<String>) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val collapsed = collapseState.isRunCollapsed(run.runId)
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.AssistantBubble, config.hazeState).respectMessageSurface()
    // 仅在活跃流式生长期间由外层 Surface 内侧承接平滑高度动画；静态手工展开由 RevealBox 单一入口管理（防双弹簧叠滞）
    val animateHeight = streaming && LocalStreamForeground.current?.value != null
    var surfacePlaced by remember(run.runId) { mutableStateOf(false) }
    if (surfacePlaced && streaming) {
        SideEffect { onRunPlaced(run.messageIds) }
    }
    val context = LocalContext.current
    val primary = run.primaryAssistant
    val rawPrimary = primary?.let { rawMessages[it.id] ?: it }
    val copy = remember(context, run.allMessages, rawMessages) {
        {
            val text = run.segments.filterIsInstance<RunSegment.AssistantSegment>()
                .mapNotNull { seg -> (rawMessages[seg.message.id] ?: seg.message).parts.copyableText().takeIf(String::isNotBlank) }
                .joinToString("\n\n")
            if (text.isNotEmpty()) copyTextToClipboard(context, text)
        }
    }
    val retry = remember(primary?.id, actions.onRegenerate) { { primary?.let { actions.onRegenerate(it.id) } ?: Unit } }
    val listen = remember(rawPrimary?.parts, onListen) {
        if (rawPrimary != null && onListen != null) ({ onListen(rawPrimary.parts.copyableText()) }) else null
    }
    val listenPhase = ttsPhase?.takeIf { rawPrimary?.parts?.any(ChatMessagePart::hasCopyableText) == true }

    Column(modifier = modifier.fillMaxWidth()) {
        RunBubbleHeader(
            run = run,
            config = config,
            collapsed = collapsed,
            surging = streaming && config.avatarSurge,
            onToggleCollapse = { collapseState.toggleRun(run.runId) },
        )
        Spacer(Modifier.height(BubbleHeaderGap))
        Surface(
            shape = BubbleCornerShape,
            color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .surface(style, BubbleCornerShape, config.hazeState)
                .onGloballyPositioned {
                    surfacePlaced = true
                    if (streaming) onRunPlaced(run.messageIds)
                },
        ) {
            ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
                // 守 §3.9 第 1 条：流式高度动画挂在拥有圆角的 Surface 内侧唯一内容列上
                val heightMotion = if (animateHeight) {
                    Modifier.animateContentSize(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                } else Modifier
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(heightMotion)
                        .padding(horizontal = Dimens.spacingM, vertical = AssistantBodyVerticalPadding),
                ) {
                    if (collapsed) {
                        RunCollapsedStrip(
                            summary = run.summary,
                            onExpand = { collapseState.setRunCollapsed(run.runId, false) },
                        )
                    } else {
                        RunBubbleBody(
                            run = run,
                            sessionId = sessionId,
                            rawMessages = rawMessages,
                            documents = documents,
                            liveReleasedTexts = liveReleasedTexts,
                            canonicalSelection = canonicalSelection,
                            selectionBodies = selectionBodies,
                            collapseState = collapseState,
                            config = config,
                            actions = actions,
                            readOnly = readOnly,
                            ttsPhase = ttsPhase,
                            onListen = onListen,
                        )
                    }
                }
            }
        }
        if (!collapsed) {
            RunBubbleFooter(
                run = run,
                config = config,
                streaming = streaming,
                readOnly = readOnly,
                actions = actions,
                ttsPhase = listenPhase,
                onCopy = copy,
                onRetry = retry,
                onListen = listen,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RunBubblePreview() {
    MioTheme {
        val asst = ChatMessage("a1", ChatRole.Assistant, listOf(
            ChatMessagePart.Thinking("先看结构"),
            ChatMessagePart.Tool("read_file", "ok"),
            ChatMessagePart.Text("已完成单泡重构。"),
        ))
        val run = projectConversationItems(listOf(asst)).first() as ConversationItem.AgentRun
        RunBubble(
            run = run,
            sessionId = "s1",
            rawMessages = mapOf(asst.id to asst),
            documents = emptyMap(),
            liveReleasedTexts = emptyMap(),
            canonicalSelection = emptyMap(),
            selectionBodies = emptyMap(),
            collapseState = RunCollapseState(),
            config = MessageDisplayConfig(assistantName = "Mio"),
            actions = RunMessageActions({}, { _, _ -> }, {}, { _, _ -> }),
            streaming = false,
            readOnly = false,
            ttsPhase = null,
            onListen = null,
        )
    }
}
