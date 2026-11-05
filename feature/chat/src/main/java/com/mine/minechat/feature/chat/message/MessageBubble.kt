package com.mine.minechat.feature.chat.message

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
import androidx.compose.ui.layout.onGloballyPositioned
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
// 思考容器与正文容器之间的行距（外层 spacedBy(4.dp)，两容器不再被大气泡包裹）
private val BlockSpacing = 4.dp
// 块装箱 grace 离场两段时长：先原位照渲染（吸收窗），再等收缩动画收完才摘节点
private const val GraceMillis = 350L
private const val GraceExitMillis = 400L

/**
 * 单条消息气泡：用户靠右（主色容器），助手靠左（头像 + 名称 + 时间 头部行 在上，正文容器在下——随内容收窄，块级组件/长文自身顶满宽）。
 * 头部行由 [MessageHeader] 渲染：助手侧头像二选一（助手 / 模型）、用户侧头像随「显示用户头像」开关显隐。
 * 气泡（[AssistantBodyBubble] / [UserBodyBubble]）显隐由「显示助手 / 用户气泡」开关控制，
 * 关闭时若「气泡毛玻璃」开启则仍糊玻璃但不叠加气泡色（tint=Transparent），否则完全透明。
 * 底部 Token 统计随「显示 Token 统计」开关显隐；思考折叠随「自动折叠思考」开关。
 * 等待首响应期的生成动效请用 [GeneratingIndicator]；[surging]=true（流式生成中的末尾助手消息且涌动开关开）时头部头像花边旋转涌动。
 * [streaming]=true（流式生成中的末条消息）时操作行 + 统计行换装为**同构占位**（高度恒定 ⇒ 收尾
 * 底边零位移，甲案 2026-11-02，机制见行组注释；同款门控，占位形态不同）。
 * [skin] + [depth]（显示深度，最新 = 0）= 显示端正则临时换肤（方案 B，库储原文只渲染变换；
 * 编辑取原文 [message]——变换文回填库会二次变换；复制双路 = 默认原文 + 显示层≠原文时更多面板
 * 露「复制显示文本」〔重算皮即屏上所见〕，自洽性见 [DisplayRegexTransformer] KDoc）；
 * 柄含脚本表 + 全值指纹 + 快照落盘仓（ChatScreen 一次装配整树下发，见 [DisplaySkinHandle]）。
 * [macroEvaluator] = 换肤期替换串/trim 条目的宏求值上下文（ST engine.js:444/:460；null = 字面，Preview 用）。
 * ④ B批拆包：主件只留换肤 remember + 双层 Column 骨架；思考/正文/附件分组渲染拆 [MessagePartBlocks]。
 * 空占位门：parts 为空（发送瞬间的在飞占位 / 异常空行）整条不渲染 ≈0 高。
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
    // 完成折盒被读位延后（D2）：true 时按流式态直显，等读位结束后再折
    foldHold: Boolean = false,
    // 异步高度落地回调：只有末条气泡由列表注入（历史消息落地不该把视口拽到底）
    onAsyncHeightLanded: (() -> Unit)? = null,
    /**
     * 实测内容高上报（px）：仅流式末条接（[MessageList] 只给末条传）——[CollapseSlack] 靠它
     * 取样「闭合前气泡多高」，作为思考框自动闭合期间的高度下限。历史气泡传 null ⇒ 零开销。
     */
    onMeasuredHeight: ((Float) -> Unit)? = null,
    /**
     * 高度下限（px）：> 0 时本气泡**报告的高度**不低于该值（内容靠上、余量透明留在底部）。
     * 思考框自动闭合时用它把气泡「冻结在闭合前的高度」，使列表测量端无从夹回 ⇒
     * 框顶与上文历史零位移（2026-10-29 用户令：只许从底部向上闭合）。
     */
    heightFloorPx: () -> Float = { 0f },
    /**
     * 高度下限的**差额帽子**（px）：下限最多只许比实测内容高这么多。
     * = 发起自动闭合那一步的自身内容高（见 [com.mine.minechat.feature.chat.message.CollapseSlack]）。
     * 0 = 帽子不生效（无测量数据，退回纯下限旧口径）。
     */
    heightSlackPx: () -> Float = { 0f },
    /** 末条消息的朗读相位（null = 非末条，不显示听按钮）。 */
    ttsPhase: com.mine.minechat.feature.chat.voice.TtsPlaybackPhase? = null,
    /** 听开关（入参 = 待合成文本，由本气泡从 parts 提取）；null = 无朗读能力。 */
    onListen: ((String) -> Unit)? = null,
) {
    val isUser = message.role == ChatRole.User
    // 空占位门：发送瞬间经 withLive 叠加进列表的空 parts 占位
    // 整条不渲染 ≈0 高——首内容 delta 到达后原地长出，列表结构
    // 零变化；历史空 parts（异常落库）同判。用户消息恒非空（发送前置校验），不受影响。
    if (message.parts.isEmpty()) return
    val context = LocalContext.current
    // 显示正则临时皮肤（ST messageFormatting script.js:1785-1814 对照）：键含脚本指纹、深度与宏指纹——
    // 任一脚本增删改 → 全列气泡重换肤（ST reloadCurrentChat 语义）；流式逐字只触发本气泡重算；
    // 消息增删改变 depth → 重算一次（可接受，与 ST 全量重渲染同量级）；宏指纹 = 求值器上下文值摘要
    // （改助手名/档案/模型/会话 → 重算刷新；纯重组/往返/重启 → 命中，见 DisplaySkinHandle KDoc）
    // （显示换肤通道 v2 · D1）：组合期**不再跑正则**——换肤改走 [rememberDisplaySkinnedParts]
    // 异步入口（命中即皮肤 / 未命中先原文 + Dispatchers.Default 有界现算），病态预设不再冻住主线程。
    // （快照层）：现算收尾 settle 记账 → 磁盘仓；冷启动/往返由磁盘提升 + 指纹命中直接出皮。
    val renderParts = rememberDisplaySkinnedParts(
        messageId = message.id,
        role = message.role,
        parts = message.parts,
        depth = depth,
        skin = skin,
        macroEvaluator = macroEvaluator,
    )
    // 高度保底 + 实测上报的挂载顺序**不可颠倒**：
    //  上报必须在保底**内侧**（先量、后撑），上报的是**真实内容高**；若挂在保底外侧，
    //  读到的就是被撑高的值 ⇒ 保底把自己当成内容高、永久自我续命（自激，闭合差额永不赎回）。
    // 测量期读值（批 5）：floor/slack 是动画态，lambda 传下去避免整条气泡每帧重组
    val floor = Modifier.bubbleHeightFloor(floorPx = heightFloorPx, slackPx = heightSlackPx)
    val measure = if (onMeasuredHeight != null) {
        Modifier.onGloballyPositioned { onMeasuredHeight(it.size.height.toFloat()) }
    } else {
        Modifier
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(floor)
            .then(measure),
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
            // 思考 / 正文作为两个独立容器（不再用大气泡把它们包在一起），块间 4dp 行距
            //
            // ⚠ 本容器**不得**挂 `animateContentSize`：高度动画必须住在各自
            // 圆角 Surface 的**内侧**。动画节点若在形状节点之上，形状节点仍按**终值**测量、底边圆角
            // 落在动画中的父高度之外被裁掉 ⇒ 屏上反复「直角切口 ↔ 圆角」（用户逐帧目视实测）。
            // 此前正是把它挂在「思考+正文」共同父容器上，已回退到各自 Surface 内（细则 → ChangeLogs）。
            Column(
                verticalArrangement = Arrangement.spacedBy(BlockSpacing),
                horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            ) {
                CompositionLocalProvider(
                    LocalBodyStreaming provides streaming,
                    // 异步高度落地总线（批 3a）：只有末条气泡接线；历史消息走默认空实现，落地不拽视口
                    LocalAsyncHeightLanded provides (onAsyncHeightLanded ?: {}),
                    // 消息内容表面显隐门（「显示消息气泡」铺开到全部内部表面）：气泡/代码块/details/
                    // 图片框/思考卡/摘要卡/盒头卡同开同关，见 LocalMessageSurfaceVisible KDoc。
                    // 盒子弹窗是独立窗口，在 FoldBoxDialog 内重设为 true（不随本门关门）。
                    LocalMessageSurfaceVisible provides config.messageBubble,
                ) {
                    MessagePartBlocks(
                        renderParts = renderParts, isUser = isUser, config = config, messageId = message.id,
                        streaming = streaming, foldHold = foldHold,
                    )
                }
            }
            val rawText = remember(message.parts) { message.parts.copyableText() }
            val displayText = remember(renderParts) { renderParts.copyableText() }
            // 操作行 + 统计行（甲案 2026-11-02「高度恒定律」）：行组高度流式期即由**同构占位**撑住
            // （§3.9-②「占位已在」+ 官方 lists 文档「异步落地前后保持尺寸一致」），生成结束**同帧
            // 换装**真行——高度零增量 ⇒ 收尾底边零位移。病根（用户报「B 有时比 A 低」）：旧形态
            // AnimatedVisibility(expand/shrink) 把整组流式期摘成 0 高、结束才长出 ~50dp，而 Pin 三源
            // 被 generating 门关死 ⇒ 增量落在跟随停火之后 ⇒ 列表停旧 max、底边被推低（残差 >5dp
            // 还会亮回底 FAB）。换装无高度动画不违 §3.9（治的是高度突变；等高换装增量 0px）；
            // 旧 expandVertically 缓入恰踩 §3.9-②「幕布式揭示」禁令。数据时序：generating 真相源
            // = kernel IDLE，晚于 persistReply 落库 ⇒ 换装时 usage/stats 必已到（落库不变量：
            // 生成回复 usage/stats 必写，MessageStatsLine 双 null 早退只在异常消息触发）。
            Column(verticalArrangement = Arrangement.spacedBy(ActionRowGap)) {
                if (streaming) {
                    MessageActionsPlaceholder()
                } else {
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
                        // 听（2026-11-04 用户令：末条消息专属，位置在重生成与更多之间）——
                        // 朗读面 = 复制面（Text + Summary，跳过思考/工具），空文本不露按钮
                        ttsPhase = if (rawText.isNotBlank()) ttsPhase else null,
                        onListen = onListen?.let { listen -> { listen(rawText) } },
                    )
                }
                if (config.tokenStats) {
                    if (streaming) {
                        MessageStatsLinePlaceholder()
                    } else {
                        MessageStatsLine(message)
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
