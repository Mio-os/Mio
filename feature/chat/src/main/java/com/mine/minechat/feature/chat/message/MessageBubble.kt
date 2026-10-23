package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.feature.chat.message.parts.FoldedBoxCard
import com.mine.minechat.feature.chat.message.parts.LocalBodyStreaming
import com.mine.minechat.feature.chat.message.parts.LocalMessageSurfaceVisible
import com.mine.minechat.feature.chat.message.parts.MessagePartBlock
import com.mine.minechat.feature.chat.message.parts.PartBlockItem
import com.mine.minechat.feature.chat.message.parts.foldBlocks
import com.mine.minechat.feature.chat.message.parts.foldKey
import com.mine.minechat.feature.chat.message.parts.groupMessageParts
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay

// 头像与正文间距（私有，仅本文件使用）
private val AvatarBubbleGap = 8.dp
// 正文/思考容器与操作行之间的行距（操作行自身尺寸已随拆分移居 MessageActions.kt）
private val ActionRowGap = 2.dp
// 思考容器与正文容器之间的行距（对齐 MR ChatMessage 外层 spacedBy(4.dp)，两容器不再被大气泡包裹）
private val BlockSpacing = 4.dp
// 操作行/统计行收放时长（ui-rules.md §3.9）：流式期整组离场、生成结束缓入——~70px 摊平成 ~3.5px/帧
private const val ActionsRevealMillis = 200
// 块装箱 grace 离场两段时长：先原位照渲染（吸收窗），再等收缩动画收完才摘节点
private const val GraceMillis = 350L
private const val GraceExitMillis = 400L

/**
 * 单条消息气泡：用户靠右（主色容器），助手靠左（头像 + 名称 + 时间 头部行 在上，正文满宽容器在下）。
 * 头部行由 [MessageHeader] 渲染：助手侧头像二选一（助手 / 模型）、用户侧头像随「显示用户头像」开关显隐。
 * 气泡（[AssistantBodyBubble] / [UserBodyBubble]）显隐由「显示助手 / 用户气泡」开关控制，
 * 关闭时若「气泡毛玻璃」开启则仍糊玻璃但不叠加气泡色（tint=Transparent），否则完全透明。
 * 底部 Token 统计随「显示 Token 统计」开关显隐；思考折叠随「自动折叠思考」开关。
 * 等待首响应期的生成动效请用 [GeneratingIndicator]；[surging]=true（流式生成中的末尾助手消息且涌动开关开）时头部头像花边旋转涌动。
 * [streaming]=true（流式生成中的末条消息）时操作行 + 统计行整组缓收离场——首内容不带 chrome
 * （rikkahub showActions = lastMessage && !loading 同款），生成结束 expand+fade 缓入回归（2026-10-14 B1）。
 * [skin] + [depth]（显示深度，最新 = 0）= 显示端正则临时换肤（方案 B，库储原文只渲染变换；
 * 编辑取原文 [message]——变换文回填库会二次变换；复制双路 = 默认原文 + 显示层≠原文时更多面板
 * 露「复制显示文本」〔重算皮即屏上所见〕，自洽性见 [DisplayRegexTransformer] KDoc）；
 * 柄含脚本表 + 全值指纹 + 快照落盘仓（ChatScreen 一次装配整树下发，见 [DisplaySkinHandle]）。
 * [macroEvaluator] = 换肤期替换串/trim 条目的宏求值上下文（ST engine.js:444/:460；null = 字面，Preview 用）。
 * 2026-09-26 ④ B批拆包：主件只留换肤 remember + 双层 Column 骨架；思考/正文/附件分组渲染拆 [MessagePartBlocks]。
 * 空占位门：parts 为空（发送瞬间的在飞占位 / 异常空行）整条不渲染 ≈0 高（2026-10-14 §3.9 首现语义）。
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
    streaming: Boolean = false,
) {
    val isUser = message.role == ChatRole.User
    // 空占位门（2026-10-14，ui-rules.md §3.9 首现语义）：发送瞬间经 withLive 叠加进列表的空 parts 占位
    // 整条不渲染 ≈0 高（rikkahub isEmptyUIMessage 同款门）——首内容 delta 到达后原地长出，列表结构
    // 零变化；历史空 parts（异常落库）同判。用户消息恒非空（发送前置校验），不受影响。
    if (message.parts.isEmpty()) return
    val context = LocalContext.current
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
            //
            // ⚠ 本容器**不得**挂 `animateContentSize`（2026-10-13 实测回退）：高度动画必须住在各自
            // 圆角 Surface 的**内侧**。动画节点若在形状节点之上，形状节点仍按**终值**测量、底边圆角
            // 落在动画中的父高度之外被裁掉 ⇒ 屏上反复「直角切口 ↔ 圆角」（用户逐帧目视实测）。
            // 此前正是把它挂在「思考+正文」共同父容器上，已回退到各自 Surface 内（细则 → ChangeLogs）。
            Column(
                verticalArrangement = Arrangement.spacedBy(BlockSpacing),
                horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            ) {
                CompositionLocalProvider(
                    LocalBodyStreaming provides streaming,
                    // 消息内容表面显隐门（「显示消息气泡」铺开到全部内部表面）：气泡/代码块/details/
                    // 图片框/思考卡/摘要卡/盒头卡同开同关，见 LocalMessageSurfaceVisible KDoc。
                    // 盒子弹窗是独立窗口，在 FoldBoxDialog 内重设为 true（不随本门关门）。
                    LocalMessageSurfaceVisible provides config.messageBubble,
                ) {
                    MessagePartBlocks(renderParts = renderParts, isUser = isUser, config = config, messageId = message.id, streaming = streaming)
                }
            }
            val rawText = remember(message.parts) { message.parts.copyableText() }
            val displayText = remember(renderParts) { renderParts.copyableText() }
            // 操作行 + 统计行（2026-10-14 B1，rikkahub 生成期关按钮行同款）：流式期整组离场，首 chunk
            // 只带内容本体（首帧落地 354→~250）；生成结束缓入（~70px/200ms ≈ 3.5px/帧，§3.9-③ 预算内）。
            // 行组无圆角 = 非形状拥有者，显隐走 AnimatedVisibility 直裁（§3.9-① 层位规则不适用）。
            AnimatedVisibility(
                visible = !streaming,
                enter = expandVertically(tween(ActionsRevealMillis)) +
                    fadeIn(tween(ActionsRevealMillis)),
                exit = shrinkVertically(tween(ActionsRevealMillis)) +
                    fadeOut(tween(ActionsRevealMillis)),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(ActionRowGap)) {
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
    }
}

/**
 * 思考/正文/附件分组渲染（2026-09-26 ④ B批拆包自 [MessageBubble]，注释与逻辑逐字平移）：
 * 块间 spacedBy Column 的唯一子件——子件把各块直接发射进父 Column，行距语义不变。
 * 2026-10-17 块装箱（→ design/功能/块装箱/方案.md）：可折块 > 3 → 前缀进盒（[FoldedBoxCard]，
 * 点击弹窗懒列表），尾部 3 块 + 粘性块原位渲染；流式期离场块走 grace 缓收（守「消失一律缓收」）。
 */
@Composable
private fun MessagePartBlocks(
    renderParts: List<ChatMessagePart>, isUser: Boolean, config: MessageDisplayConfig, messageId: String, streaming: Boolean,
) {
    // 分组是纯函数（唯一输入就是 renderParts 本身）⇒ remember 掉「内容没变」的重组（换肤表/显示配置/
    // 主题变化引起的重组）；流式期 parts 变 ⇒ 上方 renderParts 换实例 ⇒ 照常重算（本气泡每 delta 一次）。
    // streaming 翻 false（生成收尾落库）那拍：fold 切完成态（全收只留最终正文）⇒ grace 缓收兜跳变。
    val blocks = remember(renderParts) { renderParts.groupMessageParts() }
    val fold = remember(blocks, streaming) { blocks.foldBlocks(streaming) }

    // —— 缓收状态（无条件组合，fold null↔有切换不重置）——「当前可见块集合」的跟踪含 fold==null 分支
    //（blocks 全可见）：纯链从「无盒」切「出盒」（中断收尾那拍）同样吃到吸入动画。
    // boxPreexisting：首次组合时盒子是否已在（冷启动/滚动回场）⇒ 常驻直渲染零动画（盒=普通容器）；
    // 首次组合没有、活着期间才长出（流式生长/停止出盒）才播缓入——首现条款只管真·首现。
    val boxPreexisting = remember { fold != null }
    var boxShown by remember { mutableStateOf(false) }
    var graceOn by remember { mutableStateOf(true) }
    var leavingBlocks by remember { mutableStateOf<List<MessagePartBlock>>(emptyList()) }
    var lastVisibleKeys by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(fold) {
        if (fold != null) boxShown = true
        val nowKeys = (fold?.inline ?: blocks).map { it.foldKey() }.toSet()
        val leaving = lastVisibleKeys - nowKeys
        lastVisibleKeys = nowKeys
        if (leaving.isNotEmpty()) {
            leavingBlocks = blocks.filter { it.foldKey() in leaving }
            graceOn = true
            try {
                delay(GraceMillis)
                graceOn = false               // 离场块开始收缩动画
                delay(GraceExitMillis)
            } finally {
                // 十九拍（2026-10-18 双份 bug 根因）：流式期下一个 delta 到达 ⇒ fold 换实例 ⇒ 本
                // 协程在 delay 中被取消 ⇒ 收尾清账从未执行 ⇒ 离场副本（已进盒的块）悬挂直排 =
                // 「盒里一份 + 原位一份」；下一拍 lastVisibleKeys 已更新 → leaving 空 → 无人再清，
                // 直到气泡滚出视口 remember 重置才自愈（用户实证「等一会儿就进去了」）。
                // 修：取消也要结算——打断即快进摘除（流式进盒观感 = 直排块消失 + 盒卡同拍展开，
                // 与顶锚下推语义一致；悬挂双份比截断动画恶劣一万倍）。
                leavingBlocks = emptyList()
            }
        } else {
            // fold 切换但无新离场：清上一拍被打断悬挂的账本（防御纵深）
            leavingBlocks = emptyList()
            graceOn = false
        }
    }

    if (fold == null) {
        blocks.forEach { PartBlockItem(it, isUser, config, messageId) }
        return
    }
    leavingBlocks.forEach { block ->
        key(block.foldKey()) {
            AnimatedVisibility(visible = graceOn, exit = shrinkVertically()) {
                PartBlockItem(block, isUser, config, messageId)
            }
        }
    }
    fold.inline.forEachIndexed { index, block ->
        if (index == fold.boxAt) {
            AnimatedVisibility(visible = boxPreexisting || boxShown, enter = expandVertically()) {
                FoldedBoxCard(fold, config)
            }
        }
        key(block.foldKey()) { PartBlockItem(block, isUser, config, messageId) }
    }
    if (fold.boxAt == fold.inline.size) {
        AnimatedVisibility(visible = boxPreexisting || boxShown, enter = expandVertically()) {
            FoldedBoxCard(fold, config)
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
