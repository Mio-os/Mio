package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.FlowExecution
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.feature.chat.message.parts.BubbleParts
import com.mine.minechat.feature.chat.message.parts.DeliverableBar
import com.mine.minechat.feature.chat.message.parts.LocalBodyStreaming
import com.mine.minechat.feature.chat.message.parts.LocalFinishingReply
import com.mine.minechat.feature.chat.message.parts.LocalFullReplyBody
import com.mine.minechat.feature.chat.message.parts.richtext.LocalHistoryMarkdown
import com.mine.minechat.feature.chat.message.parts.richtext.LocalPreparedMarkdown
import com.mine.minechat.feature.chat.message.parts.LocalMessageSurfaceVisible
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay

// 头像与正文间距（私有，仅本文件使用）
private val AvatarBubbleGap = 8.dp
// 正文/思考容器与操作行之间的行距（操作行自身尺寸已随拆分移居 MessageActions.kt）
private val ActionRowGap = 2.dp
// 思考容器与正文容器之间的行距（外层 spacedBy(4.dp)，两容器不再被大气泡包裹）
private val BlockSpacing = 4.dp
// 统计行/快捷栏显隐动画时长（§3.9：首现原地长出、消失一律缓收；AnimatedVisibility 展开+淡入语义）
private const val ChromeEnterMillis = 220
private const val ChromeExitMillis = 300

// 单条消息气泡：用户靠右、助手靠左（头部行 + 正文 + 交付栏 + 快捷栏 + 统计栏——**竖序恒定**，
// 显隐只是显隐：流式期快捷栏整个隐藏（不留占位），生成结束原地长出；统计栏流式期实时跳动），
// 随内容收窄。各区块显隐由 MessageDisplayConfig 开关控制；等待转圈 = ghost 悬挂层（零布局高度）；
// skin+depth 供显示端正则换肤。
@Composable
fun MessageBubble(
    message: ChatMessage,
    versions: List<String>?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    onExpandEdit: ((String, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    skin: DisplaySkinHandle? = null,
    depth: Int = 0,
    macroEvaluator: DisplayMacroEvaluator? = null,
    surging: Boolean = false,
    streaming: Boolean = false,
    // 完成折盒被读位延后（D2）：true 时按流式态直显，等读位结束后再折
    foldHold: Boolean = false,
    // 助手消息的朗读相位（null = 用户行/无朗读能力，不显示听按钮）。
    ttsPhase: com.mine.minechat.feature.chat.voice.TtsPlaybackPhase? = null,
    // 听开关（入参 = 待合成文本）；null = 无朗读能力。
    onListen: ((String) -> Unit)? = null,
    flowRun: FlowExecution? = null,
    readOnly: Boolean = false,
    sessionId: String = "",
) {
    val slice = LocalReadBodySlice.current?.section
    val showStart = slice == null || slice == ReadSlice.Head
    val showEnd = slice == null || slice == ReadSlice.Tail
    val isUser = message.role == ChatRole.User
    val blockEntry = rememberStreamEntryScope(message.parts)
    // 空占位门：发送瞬间的空 parts 占位整条不渲染（≈0 高），首内容到达后原地长出。
    if (message.parts.isEmpty() && message.workspaceChangeIds.isEmpty() && flowRun == null) return
    val finishing = LocalFinishingReply.current
    val bodyStreaming = !isUser && (streaming || finishing)
    var fullBody by rememberSaveable(message.id) { mutableStateOf(false) }
    if (bodyStreaming && !fullBody) SideEffect { fullBody = true }
    val context = LocalContext.current
    val copy = { copyTextToClipboard(context, message.parts.copyableText()) }
    val retry = { onRegenerate(message.id) }
    val listenPhase = ttsPhase?.takeIf { message.parts.any { part -> part.hasCopyableText() } }
    val listen = onListen?.let { play -> { play(message.parts.copyableText()) } }
    // 显示正则临时皮肤：键含脚本指纹、深度与宏指纹，任一变即全列重换肤；
    // 组合期不跑正则，走 rememberDisplaySkinnedParts 异步入口，现算收尾 settle 记账落磁盘仓。
    val renderParts = LocalPreparedMarkdown.current?.parts ?: rememberDisplaySkinnedParts(
        messageId = message.id,
        role = message.role,
        parts = message.parts,
        depth = depth,
        skin = skin,
        macroEvaluator = macroEvaluator,
        includeThinking = false,
        markdownLatex = config.latexEnabled.takeIf { config.markdownEnabled && !bodyStreaming },
        freeze = finishing,
    )
    val thinkingSkin: @Composable (ChatMessagePart.Thinking) -> String = { part ->
        val rendered = rememberDisplaySkinnedParts(
            messageId = "",
            role = message.role,
            parts = remember(part) { listOf(part) },
            depth = depth,
            skin = skin,
            macroEvaluator = macroEvaluator,
        )
        (rendered.single() as ChatMessagePart.Thinking).content
    }
    // 外层 Box = 气泡体，等待提示由消息列表叠在末条下方。
    Box(modifier = modifier.streamBlockEntry(blockEntry).fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        ) {
        // 头部行：助手侧始终显示（二选一发头像内容）；用户侧随「显示用户头像」开关（关则整行不显示，也不留间距）
            val showHeader = if (isUser) config.userAvatar else true
            if (showHeader && showStart) {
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
                        LocalFullReplyBody provides (bodyStreaming || fullBody),
                        LocalHistoryMarkdown provides (!streaming && !finishing && !(isUser && message.createdAt == 0L)),
                        LocalThinkingSkin provides thinkingSkin,
                        LocalStreamBlockEntry provides blockEntry,
                        // 消息内容表面显隐门：气泡/代码块/图片框等全部内部表面随「显示消息气泡」同开同关。
                        LocalMessageSurfaceVisible provides config.messageBubble,
                    ) {
                        MessageBubbleContent(
                            message = message,
                            displayedParts = renderParts,
                            enabled = !streaming && !bodyStreaming &&
                                (slice == null || slice == ReadSlice.Part || slice == ReadSlice.Body),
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
                                    renderParts = renderParts, isUser = isUser, config = config, messageId = message.id, flowRun = flowRun.takeIf { showStart },
                                )
                            }
                        }
                    }
                    // 交付栏：气泡下方单行胶囊带（空集零占位；旧消息流交付卡待统一退役）
                    val deliverables = remember(renderParts) {
                        renderParts.filterIsInstance<ChatMessagePart.Deliverable>()
                    }
                    if (showEnd && deliverables.isNotEmpty()) {
                        Box(Modifier.streamBlockEntry(blockEntry)) { DisableSelection { DeliverableBar(deliverables) } }
                    }
                }
                if (showEnd && !isUser && !streaming && sessionId.isNotEmpty() && message.workspaceChangeIds.isNotEmpty()) {
                    com.mine.minechat.feature.chat.message.parts.WorkspaceChangeCards(sessionId, message.id, message.workspaceChangeIds, readOnly, Modifier.streamBlockEntry(blockEntry))
                }
                // 快捷栏（交付栏之下、统计栏之上；竖序恒定——隐藏只是显隐，流式期整个不在不留占位，
                // 生成结束原地长出〔AnimatedVisibility 展开+淡入〕，消失一律缓收）
                AnimatedVisibility(
                    visible = showEnd && !streaming && !readOnly,
                    enter = expandVertically(tween(ChromeEnterMillis), expandFrom = Alignment.Top) +
                        fadeIn(tween(ChromeEnterMillis)),
                    exit = shrinkVertically(tween(ChromeExitMillis)) + fadeOut(tween(ChromeExitMillis)),
                ) {
                    DisableSelection {
                        MessageActions(
                            messageId = message.id,
                            message = message,
                            versions = versions,
                            onCopy = copy,
                            onRegenerate = retry,
                            onSwipeVersion = onSwipeVersion,
                            ttsPhase = listenPhase,
                            onListen = listen,
                        )
                    }
                }
                // 统计栏（最底；竖序恒定）：流式期实时跳动，统计没到/无统计不占位——首现原地长出，消失缓收
                if (showEnd && config.tokenStats) {
                    val hasStats = message.usage != null || message.stats != null
                    val statsVisibility = remember { MutableTransitionState(hasStats && !streaming) }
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

@Preview(showBackground = true)
@Composable
private fun MessageBubblePreview() {
    MineChatTheme {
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
                versions = listOf("a1", "a2"),
                onRegenerate = {},
                onSwipeVersion = { _, _ -> },
                onDelete = {},
                onEdit = { _, _ -> },
            )
        }
    }
}
