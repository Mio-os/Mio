package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.voice.LocalTtsPlayback

/**
 * 消息列表：按序渲染各消息气泡；等待首响应期的转圈住在末尾锚点 item 内（首字符到 shrink 缓收，
 * [GeneratingIndicator]）；生成中且「消息生成头像涌动」开关开启时，末尾流式助手消息的头像花边旋转涌动。
 * [versions] 为每个消息 id → 同轮全部版本 id；[onRegenerate]/[onSwipeVersion] 透传给气泡操作行。
 * [skin] = 换肤上下文柄（脚本表 + 指纹 + 快照仓，ChatScreen 一次装配），逐条按**显示深度**
 * （从最新往回数，最新 = 0，ST script.js:1806）派发给气泡；[macroEvaluator] = 换肤期宏求值
 * 上下文（稳定实例透传，上下文值指纹入缓存键，见 DisplayMacroEvaluator KDoc）。
 * [sessionId] + [savedScroll] 实现会话维度滚动位置记忆（像素级 index+offset 对；离开时贴底 =
 * [SavedScroll.Bottom] 哨兵，切回直接收敛式钉底）：[savedScroll] 由上层持有（跨 AnimatedContent 切换存活），
 * **Phase 3 起其实现为 [SavedScrollStore]**（内存表 + 只记最后所在会话的落盘）。
 *
 * 滚动架构 = **单写者**：一切程序滚动意图（会话定位 / 结构落底 / 逐字钉底 /
 * 显式回底 / 键盘补偿）一律以 [ScrollCommand] 排进 [ScrollDirector] 串行队列，由它独家执行；
 * 本文件只声明意图、判定跟随态（[FollowStateObserver]）与记录位置（只读），零直接滚动调用
 * （另经 [LocalRenderCommitTick] 向正文渲染层下发渲染提交脉冲，作逐字钉底的点火源之一）。
 * ⚠ **六个滚动副作用已移出本文件**→ [MessageListScrollEffects]：
 * 那里的**声明序 = 执行序**（含 `positioned` 闸：恢复效应跑过之前不写回，否则首个非空帧的空
 * `layoutInfo` 会写一枚 `Bottom` 把刚 seed 的位置冲掉 = 「切回被拽到底」的根因）。
 * 阶段 5：分页接线（[hasOlder] / [onLoadOlder]，意图⑤ 预取）同迁该文件，本件只做透传。
 * ④ B批拆包：主件只留状态基建 + 副作用声明序；列表壳（CompositionLocal 下发 + LazyColumn +
 * FAB）拆 [MessageListBody]，条目 DSL 拆 [messageItems]（LazyListScope 扩展，非组合函数）。
 * **（#31）**：壳体连 [rememberJumpFabVisible] 一并搬至 `MessageListBody.kt`（本件撞 300 硬限），
 * 并新增翻面落位原语 [ListAnchor]（列表级构造、经 LocalListAnchor 下发）。**二十拍翻面
 * 退役**：落位职责全链拆除，ListAnchor 瘦身为读位意图上报通道（见其 KDoc）。
 */
// 列表底部在输入框上方额外留白（最后一条消息停在输入框上方 32dp）；
// internal 而非 private：列表壳拆出 MessageListBody.kt 后两处消费（本件贴底锚线 / 壳体 contentPadding.bottom）
internal val listBottomSpacingAboveInput = 32.dp
// 生成结束后保底高度的收回时长：残留空隙瞬裁 = 又一次「顶边下沉」；按 §3.9 摊开缓收
private const val SlackReleaseMillis = 200
// 列表末尾锚点与转圈缓收常量随条目 DSL拆至 MessageListItems.kt（2026-11-04 守硬门）

@Composable
fun MessageList(
    messages: List<ChatMessage>,
    generating: Boolean,
    awaitingFirstToken: Boolean = false,
    // 轮间等待（工具循环）：与首响等待同款转圈；分开传是因为滚动意图③只认首响等待的上升沿
    awaitingRound: Boolean = false,
    // #65 M2：流程 Run 当前节点名（转圈旁显示；null = 非流程）
    flowNode: String? = null,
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
    // 悬浮顶栏内衬：只推后首项起点、不缩容器视口（语义见 MessageListBody KDoc）
    contentTopInset: Dp = 0.dp,
) {
    // L3 预组合窗口回退现场：foundation 1.13.0-alpha01 的 rememberLazyListState(prefetchStrategy =
    // LazyListPrefetchStrategy(3)) 实测整列表无法滚动（alpha 实验 API 缺陷），已摘除；待 foundation 稳定版再评估
    val listState = rememberLazyListState()
    val sid = sessionId.orEmpty()
    // 消息朗读（2026-11-04 用户令：只有最后一条消息可以「听」）：Local 控制器 + 状态在组合层收集
    // （messageItems 是非组合 DSL，收口只能在这里）；整页同一时刻只有一个播放源，末条限定免队列/互斥
    val ttsController = LocalTtsPlayback.current
    val ttsState = ttsController?.state?.collectAsStateWithLifecycle()?.value

    // 单写者基建：触摸标志（被动观察）+ 跟随判定态 + 滚动总指挥（串行执行一切滚动指令）
    val touchFlag = remember { ListTouchFlag() }
    val followState = remember(listState) { FollowState() }
    val director = rememberScrollDirector(listState, followState, touchFlag)
    // 收缩保底高度（2026-10-29 用户令「顶边一格不许动，只许从底往上闭合」）：
    // 框闭合时气泡变矮，LazyList 会把 scrollPosition 夹回新 max ⇒ 内容整体下挪 ⇒ 框顶下沉。
    // 唯一正解 = 让气泡**报告的高度**在收缩期不缩：多出的那段透明留在底部，等正文长回来原价赎回。
    val collapseSlack = remember(listState) { CollapseSlack() }
    // 末条气泡换代（新消息 / 换会话）⇒ 硬复位，旧下限不串到新气泡
    LaunchedEffect(messages.lastOrNull()?.id) { collapseSlack.reset() }
    // 完成折盒是否被读位挡住（D2：读位优先，读完再折）。只在「生成刚结束、且还没折」这个窗口里读；
    // 一旦折过（或本来就没折）就锁存 false，避免读位状态反复变化导致折了又弹开。
    var foldHeld by remember(messages.lastOrNull()?.id) { mutableStateOf(false) }
    // 只在「生成结束那一拍」决定要不要延后折；之后再有人点开历史卡不会把已折的末条重新摊开
    LaunchedEffect(generating) {
        if (generating) foldHeld = false else foldHeld = followState.isReading
    }
    // 读位一结束就放行折叠（折盒范围不变，只是把那一刻推后）
    LaunchedEffect(followState.isReading) {
        if (!followState.isReading) foldHeld = false
    }
    // 收尾保底时基（批 3b）：折盒 = 350ms 吸收 + 400ms 收缩，旧版在 generating=false 就起跑 200ms 释放，
    // 等于「保底撤到一半时折盒才刚开始」。改成：生成结束先保 750ms 再释放，与折盒同一时基。
    var floorHold by remember { mutableStateOf(false) }
    LaunchedEffect(generating) {
        if (generating) {
            floorHold = false
        } else {
            floorHold = true
            delay(750)
            floorHold = false
        }
    }
    // 生成结束把保底**平滑**收回（缓收）：残留空隙若瞬裁 = 又一次下沉；按 §3.9 摊到 ~200ms。
    // 读位 hold 期间不撤保底（折叠还没发生，撤了会先塌一截）。
    val floorRelease by animateFloatAsState(
        targetValue = if (generating || foldHeld || floorHold) 1f else 0f,
        animationSpec = tween(SlackReleaseMillis),
        label = "collapseSlackRelease",
    )
    // 一旦回到跟随，已武装的下限立即作废：跟随中不许留透明垫高（否则旧下限会把空白一直挂着，
    // 直到内容长回来才「赎回」——正是用户看到的那段空白）。非跟随期 arm 的保底仍按内容长回自然失效。
    LaunchedEffect(followState.following) {
        if (followState.following) collapseSlack.reset()
    }
    // 上报口：自动闭合意图给 thinking 卡，气泡实测高给保底器（保底只在流式末条生效）
    // 读位保底：hold 期间折叠尚未发生，保底必须维持（否则先塌一截）。
    // 批 5：floorRelease 是每帧变化的动画态，直接乘会让整列表 200ms 每帧重组；
    // 改传 lambda 在**测量期**取值（bubbleHeightFloor 本来就在测量期调用 floorPx/slackPx）。
    val floorBase = collapseSlack.floorPx
    val slackBase = collapseSlack.slackPx
    // 差额帽子（2026-11-04 收窄取样口径）：下限只许比内容高「本次闭合自报的那点」——
    // 用户手动收起整条展开链时，旧下限不再把气泡撑出一大片空白（见 CollapseSlack KDoc）
    val listAnchor = remember(director, collapseSlack) {
        ListAnchor(
            onReadingStart = { director.send(ScrollCommand.ReadingStart(it)) },
            onReadingEnd = { director.send(ScrollCommand.ReadingEnd(it)) },
            // 保底只在**非跟随**（用户已翻回去读）时 arm：跟随中底部就在眼前，垫高 = 底部留一段
            // 透明空白（2026-11-05 用户实测「收缩后中间还有一小截空白」的真因）。
            // 跟随中收缩改由 animateContentSize 平滑变矮、库自己 clamp 到底——底边跟锚线，零空白零跳。
            onCollapse = { if (!followState.following) collapseSlack.arm(it) },
            onBubbleHeight = { collapseSlack.onBubbleHeight(it) },
            onFollowEpoch = { followState.followEpoch },
            onIsReading = { followState.isReading },
            onHeightLanded = { director.send(ScrollCommand.Pin) },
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
    // 整体移出本文件：**声明序 = 执行序**的时序契约随迁，见 [MessageListScrollEffects]。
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

    // 「回到底部」FAB：显隐判定见 [rememberJumpFabVisible]，点击 = 显式回底指令（恢复跟随 + 收敛落底）
    val fabVisible = rememberJumpFabVisible(listState, bottomPaddingPx, generating, followState)

    MessageListBody(
        listState = listState, touchFlag = touchFlag,
        innerPadding = innerPadding, contentTopInset = contentTopInset,
        renderTick = renderTick, listAnchor = listAnchor,
        fabVisible = fabVisible, onJumpToBottom = { director.jumpToBottom() },
        modifier = modifier,
    ) {
        messageItems(
            messages = messages, versions = versions,
            generating = generating, awaitingFirstToken = awaitingFirstToken, awaitingRound = awaitingRound,
            flowNode = flowNode,
            config = config, skin = skin, macroEvaluator = macroEvaluator,
            onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
            onDelete = onDelete, onEdit = onEdit,
            // 传 lambda：floorRelease 是逐帧动画态，在测量期读值可避免整列表每帧重组（批 5）
            bubbleFloorPx = { floorBase * floorRelease },
            bubbleSlackPx = { slackBase * floorRelease },
            listAnchor = listAnchor,
            foldHold = foldHeld,
            ttsController = ttsController,
            ttsState = ttsState,
        )
    }
}

/**
 * 条目 DSL 已拆至 MessageListItems.kt（2026-11-04 守 300 硬门；
 * 含末条朗读相位与「听」开关的穿参）。
 */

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
