package com.mine.mio.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.motion.MioEaseOut
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.feature.chat.message.parts.AssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.BubbleParts
import com.mine.mio.feature.chat.message.parts.DeliverableBar
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.hasVisibleAssistantBody
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.LocalMessagePhase
import com.mine.mio.feature.chat.message.parts.MessagePhase
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme

// 头像与正文间距（私有，仅本文件使用）
private val AvatarBubbleGap = 8.dp
// 正文/思考容器与操作行之间的行距（操作行自身尺寸已随拆分移居 MessageActions.kt）
private val ActionRowGap = 2.dp
// 思考容器与正文容器之间的行距（外层 spacedBy(4.dp)，两容器不再被大气泡包裹）
private val BlockSpacing = 4.dp
// 统计行/快捷栏显隐动画时长（§3.9：首现原地长出、消失一律缓收；AnimatedVisibility 展开+淡入语义）
private const val ChromeEnterMillis = 220
private const val ChromeExitMillis = 300
// 流式正文首次显现时的纯透明度柔化时长（零 scale(0)、零高度跳变干扰 StickToBottomSpring）
private const val BodyRevealMillis = 140

// 单条消息气泡：用户靠右、助手靠左（头部行 + 正文 + 交付栏 + 快捷栏 + 统计栏——**竖序恒定**，
// 显隐只是显隐：流式期快捷栏整个隐藏（不留占位），生成结束原地长出；统计栏流式期实时跳动），
// 随内容收窄。各区块显隐由 MessageDisplayConfig 开关控制；等待转圈 = ghost 悬挂层（零布局高度）；
// 渲染只消费上游内容加工车间产出的 PreparedMessage（已含换肤、引用与分块），气泡层零文本处理。
@Composable
internal fun MessageBubble(
    message: ChatMessage,
    versions: List<String>?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    onUnfoldSummary: ((String) -> Unit)? = null,
    onExpandEdit: ((String, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    prepared: PreparedMessage = remember(message, config.markdownEnabled, config.latexEnabled) {
        PreparedMessage.plain(message, config.markdownEnabled, config.latexEnabled)
    },
    surging: Boolean = false,
    streaming: Boolean = false,
    sessionBusy: Boolean = streaming,
    isGreeting: Boolean = false,
    // 完成折盒被读位延后（D2）：true 时按流式态直显，等读位结束后再折
    // 助手消息的朗读相位（null = 用户行/无朗读能力，不显示听按钮）。
    ttsPhase: com.mine.mio.core.audio.TtsPlaybackPhase? = null,
    // 听开关（入参 = 待合成文本）；null = 无朗读能力。
    onListen: ((String) -> Unit)? = null,
    readOnly: Boolean = false,
) {
    val isUser = message.role == ChatRole.User
    // 空占位门：发送瞬间的空 parts 占位整条不渲染（≈0 高），首内容到达后原地长出。
    if (message.parts.isEmpty()) return
    val providedPhase = LocalMessagePhase.current
    val phase = when {
        isUser -> if (message.createdAt == 0L) MessagePhase.Pending else MessagePhase.Settled
        providedPhase != MessagePhase.Settled -> providedPhase
        streaming -> MessagePhase.Streaming
        else -> MessagePhase.Settled
    }
    val bodyStreaming = !isUser && phase.isActive
    // 纯展示输入：上游内容加工车间已统一产出换肤（含思考）、内联引用与块分组。
    val renderParts = prepared.parts
    val timeline = remember(isUser, prepared.blocks) {
        if (isUser) AssistantProcessTimeline.Empty else extractAssistantProcessTimeline(prepared.blocks)
    }
    val hasVisibleBody = remember(isUser, renderParts) {
        if (isUser) true else hasVisibleAssistantBody(renderParts)
    }
    // Pure Muse/Gemini 模式：流式纯思考/工具阶段（尚无可见正文/成果）返回 0px 零空气泡壳，
    // 仍保留在 LazyColumn rows 中稳住 key 与 TopStageAnchor，实时进度交由底部 LiveExecutionPill 独占呈现。
    if (!isUser && bodyStreaming && !hasVisibleBody) return
    // 已结束但既无可见正文又无执行过程（例如纯空白分片）不渲染空气泡。
    if (!isUser && !hasVisibleBody && !timeline.hasProcess) return
    // 历史定稿气泡直出快捷栏与统计行（零 AnimatedVisibility / Transition 状态机），流式期进入的末条仍保留原地展开动效。
    val animateChrome = remember(message.id) { ChromeAnimationFlag(bodyStreaming) }
    if (bodyStreaming && !animateChrome.value) animateChrome.value = true
    var revealDone by remember(message.id) { mutableStateOf(isUser || !bodyStreaming) }
    val revealAlpha = if (!revealDone) remember(message.id) { Animatable(0f) } else null
    if (revealAlpha != null) {
        LaunchedEffect(revealAlpha) {
            revealAlpha.animateTo(1f, tween(durationMillis = BodyRevealMillis, easing = MioEaseOut))
            revealDone = true
        }
    }
    val revealModifier = if (revealAlpha != null) {
        Modifier.graphicsLayer { alpha = revealAlpha.value }
    } else {
        Modifier
    }
    val context = LocalContext.current
    val copy = remember(context, message.parts) { { copyTextToClipboard(context, message.parts.copyableText()) } }
    val retry = remember(onRegenerate, message.id) { { onRegenerate(message.id) } }
    val listenPhase = ttsPhase?.takeIf { message.parts.any { part -> part.hasCopyableText() } }
    val listen = remember(onListen, message.parts) { onListen?.let { play -> { play(message.parts.copyableText()) } } }
    // 外层 Box = 气泡体，等待提示由消息列表叠在末条下方。
    Box(modifier = modifier.fillMaxWidth().then(revealModifier)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        ) {
        // 头部行：助手侧始终显示（二选一发头像内容）；用户侧随「显示用户头像」开关（关则整行不显示，也不留间距）
            val showHeader = if (isUser) config.userAvatar else true
            if (showHeader) {
                // modelId 传本条的模型（落库字段）：切模型不改写历史气泡的头像/名称
                Column(
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                ) {
                    DisableSelection {
                        MessageHeader(
                            isUser = isUser,
                            config = config,
                            createdAt = message.createdAt,
                            surging = surging,
                            modelId = message.modelId,
                        )
                    }
                    Spacer(Modifier.height(AvatarBubbleGap))
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(ActionRowGap),
                horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            ) {
                // 思考 / 正文两个独立容器，块间 4dp 行距；本容器不得挂 animateContentSize——
                // 高度动画必须住在各自圆角 Surface 内侧，否则圆角底边被裁出直角切口。
                Column(
                    verticalArrangement = Arrangement.spacedBy(BlockSpacing),
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                ) {
                    CompositionLocalProvider(
                        LocalBodyStreaming provides bodyStreaming,
                        // 消息内容表面显隐门：气泡/代码块/图片框等全部内部表面随「显示消息气泡」同开同关。
                        LocalMessageSurfaceVisible provides config.messageBubble,
                    ) {
                        MessageBubbleContent(
                            message = message,
                            displayedParts = renderParts,
                            enabled = !streaming && !bodyStreaming,
                            sessionBusy = sessionBusy,
                            isGreeting = isGreeting,
                            readOnly = readOnly,
                            config = config,
                            ttsPhase = listenPhase,
                            onCopy = copy,
                            onRetry = retry,
                            onListen = listen,
                            onExpandEdit = onExpandEdit,
                            onEdit = onEdit,
                            onDelete = onDelete,
                        ) {
                            // SelectionContainer 叠放直接子项。保持单列根，确保混合附件与正文竖排。
                            Column(
                                verticalArrangement = Arrangement.spacedBy(BlockSpacing),
                                horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                            ) {
                                BubbleParts(
                                    prepared = prepared, isUser = isUser, config = config, messageId = message.id,
                                    timeline = timeline,
                                    onUnfoldSummary = onUnfoldSummary?.takeIf { !sessionBusy && !readOnly },
                                )
                            }
                        }
                    }
                    // 交付栏：气泡下方单行胶囊带（空集零占位；旧消息流交付卡待统一退役）
                    val deliverables = remember(renderParts) {
                        renderParts.filterIsInstance<ChatMessagePart.Deliverable>()
                    }
                    if (deliverables.isNotEmpty()) {
                        DisableSelection { DeliverableBar(deliverables) }
                    }
                }
                // 快捷栏（交付栏之下、统计栏之上；竖序恒定——流式期隐藏，结束后平滑长出）
                if (!animateChrome.value) {
                    if (!bodyStreaming && !readOnly) {
                        DisableSelection {
                            MessageActions(
                                messageId = message.id,
                                message = message,
                                versions = versions,
                                isGreeting = isGreeting,
                                sessionBusy = sessionBusy,
                                onCopy = copy,
                                onRegenerate = retry,
                                onSwipeVersion = onSwipeVersion,
                                ttsPhase = listenPhase,
                                onListen = listen,
                            )
                        }
                    }
                } else {
                    AnimatedVisibility(
                        visible = !bodyStreaming && !readOnly,
                        enter = expandVertically(tween(ChromeEnterMillis), expandFrom = Alignment.Top) +
                            fadeIn(tween(ChromeEnterMillis)),
                        exit = shrinkVertically(tween(ChromeExitMillis)) + fadeOut(tween(ChromeExitMillis)),
                    ) {
                        DisableSelection {
                            MessageActions(
                                messageId = message.id,
                                message = message,
                                versions = versions,
                                isGreeting = isGreeting,
                                sessionBusy = sessionBusy,
                                onCopy = copy,
                                onRegenerate = retry,
                                onSwipeVersion = onSwipeVersion,
                                ttsPhase = listenPhase,
                                onListen = listen,
                            )
                        }
                    }
                }
                // 统计栏（最底；竖序恒定）：流式期实时跳动，统计没到/无统计不占位——首现原地长出，重入不重播
                if (config.tokenStats) {
                    val hasStats = message.usage != null || message.stats != null
                    if (!animateChrome.value) {
                        if (hasStats) {
                            DisableSelection { MessageStatsLine(message) }
                        }
                    } else {
                        val statsVisibility = remember { MutableTransitionState(hasStats) }
                        statsVisibility.targetState = hasStats
                        AnimatedVisibility(
                            visibleState = statsVisibility,
                            enter = expandVertically(tween(ChromeEnterMillis), expandFrom = Alignment.Top) +
                                fadeIn(tween(ChromeEnterMillis)),
                            exit = shrinkVertically(tween(ChromeExitMillis)) + fadeOut(tween(ChromeExitMillis)),
                        ) {
                            DisableSelection { MessageStatsLine(message) }
                        }
                    }
                }
            }
        }
    }
}

private class ChromeAnimationFlag(var value: Boolean)

@Preview(showBackground = true)
@Composable
private fun MessageBubblePreview() {
    MioTheme {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            MessageBubble(
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("帮我看看这段代码有什么问题")), createdAt = 1_700_000_000_000L),
                versions = listOf("u1"),
                onRegenerate = {},
                onSwipeVersion = { _, _ -> },
                onDelete = {},
                onEdit = { _, _ -> },
            )
            MessageBubble(
                ChatMessage(
                    "a1", ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking("先读一下代码，再逐行检查潜在问题……"),
                        ChatMessagePart.Tool("web_search", "……"),
                        ChatMessagePart.Thinking("综合搜索结果，确定最终回复。"),
                        ChatMessagePart.Text("这段代码主要有一个空指针风险。"),
                    ),
                    createdAt = 1_700_000_000_000L,
                    finishedAt = 1_700_000_004_500L,
                    usage = TokenUsage(promptTokens = 1284, cachedTokens = 640, completionTokens = 356),
                ),
                versions = listOf("a1"),
                onRegenerate = {},
                onSwipeVersion = { _, _ -> },
                onDelete = {},
                onEdit = { _, _ -> },
            )
        }
    }
}
