package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.renderengine.latex.LocalLatexMeasurer
import com.mine.minechat.core.renderengine.latex.rememberLatexInlineMeasurer

/**
 * 消息列表：按序渲染各消息气泡；等待首响应期在末尾追加转圈指示器（[GeneratingIndicator]）；
 * 生成中且「消息生成头像涌动」开关开启时，末尾流式助手消息的头像花边旋转涌动。
 * [versions] 为每个消息 id → 同轮全部版本 id；[onRegenerate]/[onSwipeVersion] 透传给气泡操作行。
 * [displayScripts] = 显示端正则脚本（方案 B 临时换肤，库储原文），逐条按**显示深度**
 * （从最新往回数，最新 = 0，ST script.js:1806）派发给气泡；[macroEvaluator] = 换肤期宏求值
 * 上下文（稳定实例透传，作气泡 remember 键，见 DisplayMacroEvaluator KDoc）。
 * [sessionId] + [savedScroll] 实现会话维度滚动位置记忆（像素级 index+offset 对；离开时贴底 =
 * [SavedScroll.Bottom] 哨兵，切回直接收敛式钉底）：[savedScroll] 由上层持有（跨 AnimatedContent 切换存活），
 * **2026-09-25 Phase 3 起其实现为 [SavedScrollStore]**（内存表 + 只记最后所在会话的落盘）。
 *
 * 滚动架构 = **单写者**（2026-09-21 换芯）：一切程序滚动意图（会话定位 / 结构落底 / 逐字钉底 /
 * 显式回底 / 键盘补偿）一律以 [ScrollCommand] 排进 [ScrollDirector] 串行队列，由它独家执行；
 * 本文件只声明意图、判定跟随态（[FollowStateObserver]）与记录位置（只读），零直接滚动调用
 * （另经 [LocalRenderCommitTick] 向正文渲染层下发渲染提交脉冲，作逐字钉底的点火源之一，2026-09-22）。
 * ⚠ **六个滚动副作用已移出本文件**（2026-09-25 Phase 3 守 300 行硬限）→ [MessageListScrollEffects]：
 * 那里的**声明序 = 执行序**（含 `positioned` 闸：恢复效应跑过之前不写回，否则首个非空帧的空
 * `layoutInfo` 会写一枚 `Bottom` 把刚 seed 的位置冲掉 = 「切回被拽到底」的根因）。
 * 2026-09-27 阶段 5：分页接线（[hasOlder] / [onLoadOlder]，意图⑤ 预取）同迁该文件，本件只做透传。
 * 2026-09-26 ④ B批拆包：主件只留状态基建 + 副作用声明序；列表壳（CompositionLocal 下发 + LazyColumn +
 * FAB）拆 [MessageListBody]，条目 DSL 拆 [messageItems]（LazyListScope 扩展，非组合函数）。
 */
// 列表底部在输入框上方额外留白（最后一条消息停在输入框上方 32dp）
private val listBottomSpacingAboveInput = 32.dp
// 列表末尾锚点（5dp 占位项）：保证「滚到底」有稳定末项落点（对齐 MR ScrollBottomKey）
private val scrollBottomAnchorSize = 5.dp

@Composable
fun MessageList(
    messages: List<ChatMessage>,
    generating: Boolean,
    awaitingFirstToken: Boolean = false,
    // 阶段 5 分页：更早的页还没驻留（顶部预取该继续往上翻）；onLoadOlder = 拼接更早一页（上层读回全链后只换窗口）
    hasOlder: Boolean = false,
    onLoadOlder: () -> Unit = {},
    versions: Map<String, List<String>>,
    displayScripts: List<RegexScript> = emptyList(),
    macroEvaluator: DisplayMacroEvaluator? = null,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    innerPadding: PaddingValues = PaddingValues(0.dp),
    config: MessageDisplayConfig = MessageDisplayConfig(),
    sessionId: String? = null,
    savedScroll: SavedScrollStore? = null,
) {
    // L3 预组合窗口回退现场（2026-09-19）：foundation 1.13.0-alpha01 的 rememberLazyListState(prefetchStrategy =
    // LazyListPrefetchStrategy(3)) 实测整列表无法滚动（alpha 实验 API 缺陷），已摘除；待 foundation 稳定版再评估
    val listState = rememberLazyListState()
    val sid = sessionId.orEmpty()

    // 单写者基建：触摸标志（被动观察）+ 跟随判定态 + 滚动总指挥（串行执行一切滚动指令）
    val touchFlag = remember { ListTouchFlag() }
    val followState = remember(listState) { FollowState() }
    val director = rememberScrollDirector(listState, followState, touchFlag)
    // 渲染提交脉冲：正文渲染层（MarkdownText 的 artifact 回灌）打点 → 跟随观察器的钉底点火源，
    // 让「高度真正落地」与「钉底电平」同一拍（见 RenderCommitTick KDoc）
    val renderTick = remember { RenderCommitTick() }

    // 贴底锚线与带宽（锚线 = 视口底 - 底部 contentPadding，与 LazyColumn contentPadding.bottom 同式）：
    // 记录器贴底判定 / 跟随观察器 / 回底 FAB 三处共用
    val density = LocalDensity.current
    val bottomPaddingPx = with(density) {
        (Dimens.spacingL + listBottomSpacingAboveInput + innerPadding.calculateBottomPadding()).toPx()
    }
    // 全部滚动副作用（记录 / IME 补偿 / 意图① 定位 / 意图② 结构落底 / 意图③ 发送回底）整体移出本文件
    // （2026-09-25 Phase 3，守 300 行硬限）：**声明序 = 执行序**的时序契约随迁，见 [MessageListScrollEffects]。
    // 调用点位置与原「记录效应」处一字不差 ⇒ 各效应之间、以及与下方 [FollowStateObserver] 的相对顺序不变。
    MessageListScrollEffects(
        listState = listState, sid = sid, messageCount = messages.size,
        savedScroll = savedScroll, director = director,
        bottomPaddingPx = bottomPaddingPx, awaitingFirstToken = awaitingFirstToken,
        hasOlder = hasOlder, onLoadOlder = onLoadOlder,
    )

    // 意图④ 生成中逐字钉底：跟随态观察器纯判定（脱离/回归/生成结束复位），点火时发 Pin 指令进串行队列。
    // 点火三源（parts 增量 / 渲染提交脉冲 / 底边越过锚线）与两轮事故教训见 [FollowStateObserver] KDoc；
    // 执行侧另有二次闸 + 手势取消观察哨（[ScrollDirector]）
    FollowStateObserver(
        listState = listState, followState = followState,
        messages = messages, generating = generating,
        bottomPaddingPx = bottomPaddingPx, touchFlag = touchFlag, renderTick = renderTick,
        onPin = { director.send(ScrollCommand.Pin) },
    )

    // 「回到底部」FAB：显隐判定见 [rememberJumpFabVisible]，点击 = 显式回底指令（恢复跟随 + 收敛落底）
    val fabVisible = rememberJumpFabVisible(listState, bottomPaddingPx, generating, followState)

    MessageListBody(
        listState = listState, touchFlag = touchFlag,
        innerPadding = innerPadding, renderTick = renderTick,
        fabVisible = fabVisible, onJumpToBottom = { director.jumpToBottom() },
        modifier = modifier,
    ) {
        messageItems(
            messages = messages, versions = versions,
            generating = generating, awaitingFirstToken = awaitingFirstToken,
            config = config, displayScripts = displayScripts, macroEvaluator = macroEvaluator,
            onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
            onDelete = onDelete, onEdit = onEdit,
        )
    }
}

/**
 * 条目 DSL（2026-09-26 ④ B批拆包自 [MessageList]；LazyListScope 扩展 = 非组合函数）：
 * 消息气泡（含显示深度 / 头像涌动）+ 首响应等待转圈 + 末尾滚动锚点。声明序与原主件逐字一致。
 */
private fun LazyListScope.messageItems(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>>,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    config: MessageDisplayConfig,
    displayScripts: List<RegexScript>,
    macroEvaluator: DisplayMacroEvaluator?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
) {
    // 头像涌动：仅命中「正在流式生成的末尾助手消息」（流式回复经 withLive 叠加恒在列表末尾）
    val lastMessageId = messages.lastOrNull()?.id
    itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
        MessageBubble(
            message = message,
            versions = versions[message.id],
            onRegenerate = onRegenerate,
            onSwipeVersion = onSwipeVersion,
            onDelete = onDelete,
            onEdit = onEdit,
            config = config,
            displayScripts = displayScripts,
            macroEvaluator = macroEvaluator,
            // 显示深度：从最新往回数，最新 = 0（ST script.js:1806；≠ prompt 语境最新 = 1）
            depth = messages.size - index - 1,
            surging = generating && config.avatarSurge &&
                message.role == ChatRole.Assistant && message.id == lastMessageId,
        )
    }
    // 生成等待期（点发送 → 收到首字符）才显示转圈；首字符一到转圈消失、由胶囊描边接管（接收期旋转）
    if (awaitingFirstToken) {
        item(key = "generating") {
            GeneratingIndicator()
        }
    }
    // 列表末尾锚点：让「滚到底」有稳定落点（对齐 MR 末尾 ScrollBottomKey）
    item(key = "scroll-bottom") {
        Spacer(Modifier.height(scrollBottomAnchorSize))
    }
}

/**
 * 列表壳：CompositionLocal 下发（公式测量器 + 渲染提交脉冲）+ LazyColumn（触摸标志/内边距/间距）+
 * 右下角回底 FAB。2026-09-26 ④ B批拆包自 [MessageList]。
 * 公式测量器列表级创建一次、经适配层 LocalLatexMeasurer 下发（滚动卡顿治理第 2 层）：
 * 行内段落测量与块级公式冷绑定同步占位（LatexFormula 终尺寸占位）共享同一实例——
 * 列表 composition 不随 item 回收销毁，测量 LRU 跨回收存活，滚回全命中；无 provider 处各自建回退。
 */
@Composable
private fun MessageListBody(
    listState: LazyListState,
    touchFlag: ListTouchFlag,
    innerPadding: PaddingValues,
    renderTick: RenderCommitTick,
    fabVisible: Boolean,
    onJumpToBottom: () -> Unit,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    val latexMeasurer = rememberLatexInlineMeasurer()
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalLatexMeasurer provides latexMeasurer,
            LocalRenderCommitTick provides renderTick,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .trackListTouch(touchFlag)
                    .padding(top = innerPadding.calculateTopPadding()),
                contentPadding = PaddingValues(
                    start = Dimens.spacingL,
                    end = Dimens.spacingL,
                    top = Dimens.spacingL,
                    bottom = Dimens.spacingL + listBottomSpacingAboveInput + innerPadding.calculateBottomPadding(),
                ),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }

        // 回底 FAB：右下角悬浮于输入栏上方，点击 = 显式回底指令
        JumpToBottomFab(
            visible = fabVisible,
            onClick = onJumpToBottom,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = Dimens.spacingL,
                    bottom = innerPadding.calculateBottomPadding() + Dimens.spacingL,
                ),
        )
    }
}

/**
 * 「回到底部」FAB 显隐：离底（overhang > 跟随带宽 [followBand]）且未处于跟随。
 * 生成中 + 跟随时 overhang 会被 chunk 增长周期性顶高（下一帧钉底又拉回），用 !following 屏蔽闪烁；
 * 已脱离 / 非生成期无钉底，overhang 即真实离底距离。只读判定，不碰滚动条。
 */
@Composable
private fun rememberJumpFabVisible(
    listState: LazyListState,
    bottomPaddingPx: Float,
    generating: Boolean,
    followState: FollowState,
): Boolean {
    val density = LocalDensity.current
    val bandPx = with(density) { followBand.toPx() }
    val visible by remember(listState, bottomPaddingPx, generating, density) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            val overhang = (last.offset + last.size) - (info.viewportEndOffset - bottomPaddingPx)
            overhang > bandPx && (!generating || !followState.following)
        }
    }
    return visible
}

@Preview(showBackground = true, heightDp = 600)
@Composable
private fun MessageListPreview() {
    MineChatTheme {
        MessageList(
            messages = listOf(
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("你好，帮我分析这段代码"))),
                ChatMessage(
                    "a1", ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking("先读代码……"),
                        ChatMessagePart.Text("这段代码的问题是……"),
                    ),
                ),
            ),
            generating = true,
            awaitingFirstToken = true,
            versions = mapOf("a1" to listOf("a1", "a2", "a3")),
            onRegenerate = {},
            onSwipeVersion = { _, _ -> },
            onDelete = {},
            onEdit = { _, _ -> },
        )
    }
}
