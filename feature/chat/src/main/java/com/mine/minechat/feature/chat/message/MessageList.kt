package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.message.parts.ThinkingProbe

/**
 * 消息列表：按序渲染各消息气泡；等待首响应期的转圈住在末尾锚点 item 内（首字符到 shrink 缓收，
 * [GeneratingIndicator]）；生成中且「消息生成头像涌动」开关开启时，末尾流式助手消息的头像花边旋转涌动。
 * [versions] 为每个消息 id → 同轮全部版本 id；[onRegenerate]/[onSwipeVersion] 透传给气泡操作行。
 * [skin] = 换肤上下文柄（脚本表 + 指纹 + 快照仓，ChatScreen 一次装配），逐条按**显示深度**
 * （从最新往回数，最新 = 0，ST script.js:1806）派发给气泡；[macroEvaluator] = 换肤期宏求值
 * 上下文（稳定实例透传，上下文值指纹入缓存键，见 DisplayMacroEvaluator KDoc）。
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
 * **2026-10-09（#31）**：壳体连 [rememberJumpFabVisible] 一并搬至 `MessageListBody.kt`（本件撞 300 硬限），
 * 并新增翻面落位原语 [ListAnchor]（列表级构造、经 LocalListAnchor 下发）。
 */
// 列表底部在输入框上方额外留白（最后一条消息停在输入框上方 32dp）；
// internal 而非 private：列表壳拆出 MessageListBody.kt 后两处消费（本件贴底锚线 / 壳体 contentPadding.bottom）
internal val listBottomSpacingAboveInput = 32.dp
// 列表末尾锚点（5dp 占位项）：保证「滚到底」有稳定末项落点（对齐 MR ScrollBottomKey）
private val scrollBottomAnchorSize = 5.dp
// 等待转圈缓收时长（ui-rules.md §3.9）：转圈瞬消 = 内容收缩单帧 clamp 下沉；缓收把下沉摊平成 ~3px/帧
private const val GeneratingIndicatorExitMillis = 300

@Composable
fun MessageList(
    messages: List<ChatMessage>,
    generating: Boolean,
    awaitingFirstToken: Boolean = false,
    // 轮间等待（工具循环）：与首响等待同款转圈；分开传是因为滚动意图③只认首响等待的上升沿
    awaitingRound: Boolean = false,
    // 阶段 5 分页：更早的页还没驻留（顶部预取该继续往上翻）；onLoadOlder = 拼接更早一页（上层读回全链后只换窗口）
    hasOlder: Boolean = false,
    onLoadOlder: () -> Unit = {},
    versions: Map<String, List<String>>,
    skin: DisplaySkinHandle? = null,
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
    // 翻面落位原语（2026-10-09，台账 #31）：代码块双击翻面时把块顶对齐列表可见顶边——根治
    // 「长块顶离屏 ⇒ LazyList 锚点越界换位 ⇒ 翻回来回不到原位」。组件只「报坐标 + 请求落位」，
    // 滚动执行权仍独家归 director（单写者铁律）
    val listAnchor = remember(director) {
        ListAnchor(
            onShiftContent = { director.send(ScrollCommand.ShiftContent(it)) },
            // 十七拍·展开即脱跟：思考卡点开 = 用户读位意图 → 观察器三源静默，防钉底传送「往上弹抖」
            onUserReading = { director.send(ScrollCommand.UserReading) },
        )
    }
    // 渲染提交脉冲：正文渲染层（MarkdownText 的 artifact 回灌）打点 → 跟随观察器的钉底点火源，
    // 让「高度真正落地」与「钉底电平」同一拍（见 RenderCommitTick KDoc）
    val renderTick = remember { RenderCommitTick() }

    // 贴底锚线与带宽（锚线 = 视口底 - 底部 contentPadding，与 LazyColumn contentPadding.bottom 同式）：
    // 记录器贴底判定 / 跟随观察器 / 回底 FAB 三处共用
    val density = LocalDensity.current
    val bottomPaddingPx = with(density) {
        (Dimens.spacingL + listBottomSpacingAboveInput + innerPadding.calculateBottomPadding()).toPx()
    }
    // 全部滚动副作用（记录 / IME 补偿+运动窗 / 意图① 定位 / 意图② 结构落底 / 意图③ 发送回底 / 意图④ 前置合流）
    // 整体移出本文件（2026-09-25 Phase 3，守 300 行硬限）：**声明序 = 执行序**的时序契约随迁，见 [MessageListScrollEffects]。
    // 调用点位置与原「记录效应」处一字不差 ⇒ 各效应之间、以及与下方 [FollowStateObserver] 的相对顺序不变。
    MessageListScrollEffects(
        listState = listState, sid = sid, messageCount = messages.size,
        savedScroll = savedScroll, director = director, followState = followState,
        bottomPaddingPx = bottomPaddingPx, awaitingFirstToken = awaitingFirstToken,
        generating = generating, liveParts = messages.lastOrNull()?.parts,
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

    // TODO(debug) 复现取证（结案后删）：把列表侧的「贴底跟随 / 是否在滚 / 首可见项 / 钉底线」持续镜像进
    // 思考探针。用 snapshotFlow 采集而非 SideEffect：后者只在重组时跑，拖动中会滞后 ⇒ 读到的不是点击
    // 当拍真值。上一轮这两字段压根没接线（恒 false）⇒ 无法回答「同样起始几何、同样动作、方向却相反」。
    // 钉底线 = 视口底 − 底部内边距（与 LazyColumn contentPadding.bottom 同式，同 MessageList 内既有算法）；
    // 卡底若恒等于它 = 贴底钉底锁住了底边 ⇒ 卡片只能向上长。这正是待验证的假设。
    LaunchedEffect(listState, followState, messages.size, bottomPaddingPx) {
        snapshotFlow {
            Triple(followState.following, listState.isScrollInProgress, listState.firstVisibleItemIndex)
        }.collect { (following, scrolling, firstIdx) ->
            ThinkingProbe.listFollowing = following
            ThinkingProbe.listScrolling = scrolling
            ThinkingProbe.firstVisibleIndex = firstIdx
            ThinkingProbe.totalItems = listState.layoutInfo.totalItemsCount
            ThinkingProbe.anchorLineY = listState.layoutInfo.viewportEndOffset - bottomPaddingPx
        }
    }

    // 「回到底部」FAB：显隐判定见 [rememberJumpFabVisible]，点击 = 显式回底指令（恢复跟随 + 收敛落底）
    val fabVisible = rememberJumpFabVisible(listState, bottomPaddingPx, generating, followState)

    // TODO(debug) 取证（结案后删）：正文出现瞬间的逐帧几何（窗口 = 首帧前后各 24 帧）。
    // 回答「正文满高插入顶下底边后，钉底补偿是同帧原子落地还是晚一帧」——探针只读 layoutInfo，
    // 不引入第二份几何状态（首轮 ThinkingProbe 全局单例串卡的教训见其 KDoc）。
    FrameGeometryProbeHost(
        listState = listState,
        followState = followState,
        bottomPaddingPx = bottomPaddingPx,
    )

    MessageListBody(
        listState = listState, touchFlag = touchFlag,
        innerPadding = innerPadding, renderTick = renderTick, listAnchor = listAnchor,
        fabVisible = fabVisible, onJumpToBottom = { director.jumpToBottom() },
        modifier = modifier,
    ) {
        messageItems(
            messages = messages, versions = versions,
            generating = generating, awaitingFirstToken = awaitingFirstToken, awaitingRound = awaitingRound,
            config = config, skin = skin, macroEvaluator = macroEvaluator,
            onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
            onDelete = onDelete, onEdit = onEdit,
        )
    }
}

/**
 * 条目 DSL（2026-09-26 ④ B批拆包自 [MessageList]；LazyListScope 扩展 = 非组合函数）：
 * 消息气泡（含显示深度 / 头像涌动 / 流式 chrome 门控）+ 末尾滚动锚点（等待转圈同居、首字符到缓收）。
 */
private fun LazyListScope.messageItems(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>>,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    awaitingRound: Boolean,
    config: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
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
            skin = skin,
            macroEvaluator = macroEvaluator,
            // 显示深度：从最新往回数，最新 = 0（ST script.js:1806；≠ prompt 语境最新 = 1）
            depth = messages.size - index - 1,
            surging = generating && config.avatarSurge &&
                message.role == ChatRole.Assistant && message.id == lastMessageId,
            // 流式中的末条（不限角色：用户消息短暂成末条的窗口被发送期发射粒度天然避开——占位与
            // generating 同拍落屏）：操作行+统计行整组离场，生成结束缓入（B1 2026-10-14）
            streaming = generating && message.id == lastMessageId,
        )
    }
    // 列表末尾锚点 + 等待转圈同居一个**常驻** item（2026-10-14，ui-rules.md §3.9）：
    // 旧形态（转圈独立 item、首字符到瞬删）+ 消息瞬插 = 测端 clamp 下沉与插入 settle 上拽的两步回弹
    // （用户目视「下沉一下再弹回」）。改常驻后：首字符到 → 转圈在本 item 内 shrink 缓收（下沉摊平，
    // 接收期旋转由胶囊描边接管）；生成结束本 item 收回纯锚点态，零结构变化。enter = None：发送瞬间
    // 的出现保持即时形态（与意图③ 回底滚动同拍吸收，不引入新入场节奏）。
    item(key = "scroll-bottom") {
        // TODO(debug) 键盘窗取证（结案后删）：哨兵节点 = 正文物理底边（帧行「哨底」列）
        val sentinelNode = rememberGeoNode(FrameGeometryProbe.LABEL_SENTINEL)
        Column(Modifier.then(sentinelNode.modifier())) {
            AnimatedVisibility(
                // 首响等待 || 轮间等待（工具循环：工具跑完 → 下一轮首 delta，含轮间压缩耗时）
                visible = awaitingFirstToken || awaitingRound,
                enter = EnterTransition.None,
                exit = shrinkVertically(tween(GeneratingIndicatorExitMillis)) +
                    fadeOut(tween(GeneratingIndicatorExitMillis)),
            ) {
                GeneratingIndicator()
            }
            Spacer(Modifier.height(scrollBottomAnchorSize))
        }
    }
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
