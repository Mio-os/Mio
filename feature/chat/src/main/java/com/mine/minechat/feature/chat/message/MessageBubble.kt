package com.mine.minechat.feature.chat.message

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.glassBorderColor
import com.mine.minechat.core.designsystem.theme.glassHazeStyle
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.feature.chat.message.parts.DocumentAttachment
import com.mine.minechat.feature.chat.message.parts.ImageAttachment
import com.mine.minechat.feature.chat.message.parts.MessagePartBlock
import com.mine.minechat.feature.chat.message.parts.SummaryBlock
import com.mine.minechat.feature.chat.message.parts.TextPart
import com.mine.minechat.feature.chat.message.parts.ThinkingBlock
import com.mine.minechat.feature.chat.message.parts.groupMessageParts
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur

// 头像与正文间距（私有，仅本文件使用）
private val AvatarBubbleGap = 8.dp
// 聊天气泡毛玻璃模糊半径（原版样式，无 tint）；开启毛玻璃时气泡改透明，糊出的背景直接透出
private val BubbleBlurRadius = 16.dp
// 正文/思考容器与操作行之间的行距（操作行自身尺寸已随拆分移居 MessageActions.kt）
private val ActionRowGap = 2.dp
// 思考容器与正文容器之间的行距（对齐 MR ChatMessage 外层 spacedBy(4.dp)，两容器不再被大气泡包裹）
private val BlockSpacing = 4.dp

/**
 * 单条消息气泡：用户靠右（主色容器），助手靠左（头像 + 名称 + 时间 头部行 在上，正文满宽容器在下）。
 * 头部行由 [MessageHeader] 渲染：助手侧头像二选一（助手 / 模型）、用户侧头像随「显示用户头像」开关显隐。
 * 气泡（[AssistantBodyBubble] / [UserBodyBubble]）显隐由「显示助手 / 用户气泡」开关控制，
 * 关闭时若「气泡毛玻璃」开启则仍糊玻璃但不叠加气泡色（tint=Transparent），否则完全透明。
 * 底部 Token 统计随「显示 Token 统计」开关显隐；思考折叠随「自动折叠思考」开关。
 * 等待首响应期的生成动效请用 [GeneratingIndicator]；[surging]=true（流式生成中的末尾助手消息且涌动开关开）时头部头像花边旋转涌动。
 * [skin] + [depth]（显示深度，最新 = 0）= 显示端正则临时换肤（方案 B，库储原文只渲染变换；
 * 编辑取原文 [message]——变换文回填库会二次变换；复制双路 = 默认原文 + 显示层≠原文时更多面板
 * 露「复制显示文本」〔重算皮即屏上所见〕，自洽性见 [DisplayRegexTransformer] KDoc）；
 * 柄含脚本表 + 全值指纹 + 快照落盘仓（ChatScreen 一次装配整树下发，见 [DisplaySkinHandle]）。
 * [macroEvaluator] = 换肤期替换串/trim 条目的宏求值上下文（ST engine.js:444/:460；null = 字面，Preview 用）。
 * 2026-09-26 ④ B批拆包：主件只留换肤 remember + 双层 Column 骨架；思考/正文/附件分组渲染拆 [MessagePartBlocks]。
 */
@Composable
fun MessageBubble(
    message: ChatMessage,
    versions: List<String>?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    skin: DisplaySkinHandle? = null,
    depth: Int = 0,
    macroEvaluator: DisplayMacroEvaluator? = null,
    surging: Boolean = false,
) {
    val isUser = message.role == ChatRole.User
    val context = LocalContext.current
    // TODO(debug) 滚动卡顿取证（结案后删）：SideEffect 只在**成功应用**的组合后跑（跳过被丢弃的重组），
    // 故计数即「真进入组合的次数」——滚回时气泡重建会在这里留下痕迹（用于判断是否重进组合）。
    SideEffect { RichPerfProbe.mark("气泡组合") }
    // TODO(debug) 复现取证（结案后删）：毛玻璃开关相关性——若卡顿帧总与「毛玻璃开」同现，
    // 则嫌疑在 haze 合成（GPU）而非解析（CPU）。只记常量标签，不做字符串拼接。
    SideEffect { RichPerfProbe.mark(if (config.glassBlur) "气泡·毛玻璃开" else "气泡·毛玻璃关") }
    // 显示正则临时皮肤（ST messageFormatting script.js:1785-1814 对照）：键含脚本指纹、深度与宏指纹——
    // 任一脚本增删改 → 全列气泡重换肤（ST reloadCurrentChat 语义）；流式逐字只触发本气泡重算；
    // 消息增删改变 depth → 重算一次（可接受，与 ST 全量重渲染同量级）；宏指纹 = 求值器上下文值摘要
    // （改助手名/档案/模型/会话 → 重算刷新；纯重组/往返/重启 → 命中，见 DisplaySkinHandle KDoc）
    // 2026-10-08（显示换肤通道 v2 · D1）：组合期**不再跑正则**——换肤改走 [rememberDisplaySkinnedParts]
    // 异步入口（命中即皮肤 / 未命中先原文 + Dispatchers.Default 有界现算），病态预设不再冻住主线程。
    // 2026-10-10（快照层）：现算收尾 settle 记账 → 磁盘仓；冷启动/往返由磁盘提升 + 指纹命中直接出皮。
    val renderParts = rememberDisplaySkinnedParts(
        messageId = message.id,
        role = message.role,
        parts = message.parts,
        depth = depth,
        skin = skin,
        macroEvaluator = macroEvaluator,
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        // 头部行：助手侧始终显示（二选一发头像内容）；用户侧随「显示用户头像」开关（关则整行不显示，也不留间距）
        val showHeader = if (isUser) config.userAvatar else true
        if (showHeader) {
            MessageHeader(isUser = isUser, config = config, createdAt = message.createdAt, surging = surging)
            Spacer(Modifier.height(AvatarBubbleGap))
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(ActionRowGap),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        ) {
            // 思考 / 正文作为两个独立容器（对齐 MR：不再用大气泡把它们包在一起），块间 4dp 行距
            Column(
                verticalArrangement = Arrangement.spacedBy(BlockSpacing),
                horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            ) {
                MessagePartBlocks(renderParts = renderParts, isUser = isUser, config = config, messageId = message.id)
            }
            val rawText = remember(message.parts) { message.parts.copyableText() }
            val displayText = remember(renderParts) { renderParts.copyableText() }
            MessageActions(
                messageId = message.id,
                versions = versions,
                message = message,
                onCopy = { copyTextToClipboard(context, rawText) },
                // 复制显示文本（皮 = 渲染期临时变换不落库）：仅显示层 ≠ 原文时露出（更多面板条件项）
                onCopyDisplay = if (displayText != rawText) {
                    { copyTextToClipboard(context, displayText) }
                } else {
                    null
                },
                onRegenerate = { onRegenerate(message.id) },
                onSwipeVersion = onSwipeVersion,
                onDelete = onDelete,
                onEdit = onEdit,
            )
            if (config.tokenStats) {
                MessageStatsLine(message)
            }
        }
    }
}

/**
 * 思考/正文/附件分组渲染（2026-09-26 ④ B批拆包自 [MessageBubble]，注释与逻辑逐字平移）：
 * 块间 spacedBy Column 的唯一子件——子件把各块直接发射进父 Column，行距语义不变。
 */
@Composable
private fun MessagePartBlocks(
    renderParts: List<ChatMessagePart>, isUser: Boolean, config: MessageDisplayConfig, messageId: String,
) {
    // 分组是纯函数（唯一输入就是 renderParts 本身）⇒ remember 掉「内容没变」的重组（换肤表/显示配置/
    // 主题变化引起的重组）；流式期 parts 变 ⇒ 上方 renderParts 换实例 ⇒ 照常重算（本气泡每 delta 一次）
    remember(renderParts) { renderParts.groupMessageParts() }.forEach { block ->
        when (block) {
            is MessagePartBlock.ThinkingBlock -> ThinkingBlock(
                block.steps,
                blur = config.glassBlur,
                hazeState = config.hazeState,
                autoCollapse = config.autoCollapseThinking,
            )
            // 富内容语境 per part（块标识 messageId+partIndex + 双开关，方案 §3.2；路由侧任一缺位照旧源码卡）
            is MessagePartBlock.ContentBlock -> ProvideRichContentContext(messageId, block.partIndex, config.mermaidEnabled, config.richHtmlEnabled) {
                when (val part = block.part) {
                    is ChatMessagePart.Text -> if (isUser) UserBodyBubble(part.content, config) else AssistantBodyBubble(part.content, config)
                    is ChatMessagePart.Image -> ImageAttachment(part.url)
                    is ChatMessagePart.Document -> DocumentAttachment(part.fileName)
                    // 压缩摘要行（阶段 4）：专用只读卡片，**不许**落进 else（落进去 = 一个空气泡，方案 §9 警告）
                    is ChatMessagePart.Summary -> SummaryBlock(part, config)
                    else -> Unit
                }
            }
        }
    }
}

/** 助手正文容器：surfaceContainerHigh 圆角气泡；气泡关闭时透明（毛玻璃开则无色玻璃 + 边框，否则完全透明）。 */
@Composable
private fun AssistantBodyBubble(content: String, config: MessageDisplayConfig, modifier: Modifier = Modifier) {
    val bubbleColor = MaterialTheme.colorScheme.surfaceContainerHigh
    // 气泡关闭时 tint=Transparent：毛玻璃仍糊但不再叠加气泡色
    val style = glassHazeStyle(
        tint = if (config.messageBubble) bubbleColor else Color.Transparent,
        blurRadius = BubbleBlurRadius,
    )
    val shape = RoundedCornerShape(16.dp)
    val haze = config.hazeState
    val useBlur = config.glassBlur && haze != null
    Surface(
        shape = shape,
        color = if (useBlur || !config.messageBubble) Color.Transparent else bubbleColor,
        // 显式 contentColor：气泡透明时 contentColorFor(Transparent) 推导不出 onSurface，正文会变黑
        contentColor = MaterialTheme.colorScheme.onSurface,
        // 毛玻璃：先 clip 圆角再 hazeBlur——hazeBlur 画矩形不认 shape，必须先裁圆角
        modifier = modifier.fillMaxWidth().then(
            if (useBlur) Modifier
                .clip(shape)
                .hazeBlur(HazeInput.Sources(haze), style)
                .border(1.dp, glassBorderColor(), shape)
            else Modifier
        ),
    ) {
        Column(modifier = Modifier.padding(Dimens.spacingM).animateContentSize()) {
            TextPart(
                content,
                blur = config.glassBlur,
                hazeState = config.hazeState,
                markdownEnabled = config.markdownEnabled,
                latexEnabled = config.latexEnabled,
                htmlEnabled = config.htmlEnabled,
            )
        }
    }
}

/** 用户消息正文容器（沿用原 primaryContainer 气泡样式）；气泡关闭时透明（毛玻璃开则无色玻璃 + 边框，否则完全透明）。 */
@Composable
private fun UserBodyBubble(content: String, config: MessageDisplayConfig, modifier: Modifier = Modifier) {
    val bubbleColor = MaterialTheme.colorScheme.primaryContainer
    val style = glassHazeStyle(
        tint = if (config.messageBubble) bubbleColor else Color.Transparent,
        blurRadius = BubbleBlurRadius,
    )
    val shape = MaterialTheme.shapes.large
    val haze = config.hazeState
    val useBlur = config.glassBlur && haze != null
    Surface(
        shape = shape,
        color = if (useBlur || !config.messageBubble) Color.Transparent else bubbleColor,
        // 显式 contentColor：气泡透明时 contentColorFor(Transparent) 推导不出 onPrimaryContainer，正文会变黑
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.then(
            if (useBlur) Modifier
                .clip(shape)
                .hazeBlur(HazeInput.Sources(haze), style)
                .border(1.dp, glassBorderColor(), shape)
            else Modifier
        ),
    ) {
        Column(modifier = Modifier.padding(Dimens.spacingM)) {
            TextPart(
                content,
                blur = config.glassBlur,
                hazeState = config.hazeState,
                markdownEnabled = config.markdownEnabled,
                latexEnabled = config.latexEnabled,
                htmlEnabled = config.htmlEnabled,
            )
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