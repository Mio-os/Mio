package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.domain.generation.videoReceiptId
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.ToolCallStatus
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.pipeline.ChainStep
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.pipeline.groupMessageParts
import com.mine.mio.feature.chat.pipeline.pairToolImages

// 打开执行过程底抽屉的回调通道（由 ChatScaffoldContent 单源下发，回合顶栏右侧流程胶囊消费）。
internal val LocalOpenProcessSheet = staticCompositionLocalOf<((String) -> Unit)?> { null }

private const val ProseMarkerMaxChars = 48
private val WhitespaceRegex = Regex("\\s+")

// 会在主气泡正文区直接渲染为媒体任务卡的已完成工具（生成视频 / 高级生图，必须含有效 task_id 回执）。
internal fun isCompletedMediaTaskTool(part: ChatMessagePart.Tool): Boolean =
    !part.running &&
        (part.name == "generate_video" || part.name == "generate_image_advanced") &&
        videoReceiptId(part.content) != null

// 穷举判定助手消息是否已出现主对话区可见正文/成果（严禁 else 分支，新增 ChatMessagePart 子类编译期强制显式归类）；
// 跟踪 inThinkingRun 与 groupMessageParts() 严格对齐：思考/工具运行期附带的工具回显图归过程抽屉，非主气泡正文。
internal fun hasVisibleAssistantBody(parts: List<ChatMessagePart>): Boolean {
    var inThinkingRun = false
    for (part in parts) {
        val visible = when (part) {
            is ChatMessagePart.Thinking,
            is ChatMessagePart.Hook,
            -> {
                inThinkingRun = true
                false
            }
            is ChatMessagePart.Tool -> {
                inThinkingRun = true
                isCompletedMediaTaskTool(part)
            }
            is ChatMessagePart.Text -> {
                if (part.content.isBlank()) {
                    false
                } else {
                    inThinkingRun = false
                    true
                }
            }
            is ChatMessagePart.Image -> part.isReplyImage() || !inThinkingRun
            is ChatMessagePart.Document,
            is ChatMessagePart.A2ui,
            is ChatMessagePart.McpApp,
            is ChatMessagePart.Summary,
            is ChatMessagePart.WebSearch,
            -> true
            // 交付物由气泡下方 DeliverableBar 单独渲染，不进 BubbleParts 主气泡体；NativeState 对 UI 完全不可见。
            is ChatMessagePart.Deliverable,
            is ChatMessagePart.NativeState,
            -> false
        }
        if (visible) return true
    }
    return false
}

// 过程活动态（回合顶栏流程胶囊与执行过程抽屉头部共用数据源）：running 工具/钩子 > 未完思考 > 完成定格。
internal sealed interface SegmentActivity {
    data object Thinking : SegmentActivity
    data class Tooling(
        val name: String,
        val status: ToolCallStatus = ToolCallStatus.RUNNING,
        val argsBytes: Int = 0,
    ) : SegmentActivity
    data class Hooking(val title: String) : SegmentActivity
    data class Done(val seconds: Float, val tools: Int, val hooks: Int = 0) : SegmentActivity
}

// 过程活动推导（纯函数）：最后一个前台活跃工具/钩子优先，其次未完成思考，否则按思考时长与工具/钩子数定格。
internal fun segmentActivityOf(steps: List<ChatMessagePart>): SegmentActivity {
    var firstThinking: ChatMessagePart.Thinking? = null
    var lastThinking: ChatMessagePart.Thinking? = null
    var thinking = false
    var toolCount = 0
    var hookCount = 0
    for (index in steps.indices.reversed()) {
        when (val step = steps[index]) {
            is ChatMessagePart.Tool -> {
                val st = step.effectiveStatus()
                if (st.isForegroundActive) {
                    return SegmentActivity.Tooling(step.name, st, step.arguments.toByteArray().size)
                }
                toolCount++
            }
            is ChatMessagePart.Hook -> {
                if (step.running) return SegmentActivity.Hooking(step.title.ifBlank { step.hookId })
                hookCount++
            }
            is ChatMessagePart.Thinking -> {
                firstThinking = step
                if (lastThinking == null) lastThinking = step
                if (step.finishedAt == null) thinking = true
            }
            else -> Unit
        }
    }
    if (thinking) return SegmentActivity.Thinking
    val start = firstThinking?.createdAt ?: 0L
    val end = lastThinking?.finishedAt ?: lastThinking?.createdAt ?: 0L
    val seconds = if (start <= 0L) 0f else ((end - start) / 1000f).coerceAtLeast(0f)
    return SegmentActivity.Done(seconds, toolCount, hookCount)
}

// 执行过程底抽屉时间线条目：统一收口整回合全部思考/工具/钩子步骤、回合内续跑事件与交错正文分隔标记。
@Immutable
internal sealed interface ProcessTimelineEntry {
    val key: String

    @Immutable
    data class Step(
        val step: ChainStep,
        override val key: String,
    ) : ProcessTimelineEntry

    @Immutable
    data class ProseMarker(
        val preview: String,
        override val key: String,
    ) : ProcessTimelineEntry

    @Immutable
    data class EventMarker(
        val source: String,
        val receiptPlacement: ReceiptPlacement?,
        val preview: String,
        val body: String,
        override val key: String,
    ) : ProcessTimelineEntry
}

// 回合内过程汇总输入源：按时间正序传入同回合所有助手消息与折入的续跑事件（GOAL / SAME_RUN）。
internal sealed interface TurnTimelineSource {
    data class Assistant(val messageId: String, val blocks: List<MessagePartBlock>) : TurnTimelineSource
    data class IntraTurnEvent(val message: ChatMessage) : TurnTimelineSource
}

// 整回合统一执行过程快照（跨交错 prose -> tool -> prose 与同回合续答全部归口）。
@Immutable
internal data class AssistantProcessTimeline(
    val entries: List<ProcessTimelineEntry>,
    val activity: SegmentActivity,
    val thinkingSeconds: Float,
    val thinkingRunning: Boolean,
    val thinkingCount: Int,
    val toolCount: Int,
    val hookCount: Int,
    val eventCount: Int = 0,
    val runningToolName: String?,
    val runningHookTitle: String?,
    val hasRunningStep: Boolean,
    val hasFailedStep: Boolean,
    val hasProcess: Boolean,
) {
    companion object {
        val Empty = AssistantProcessTimeline(
            entries = emptyList(),
            activity = SegmentActivity.Done(0f, tools = 0, hooks = 0),
            thinkingSeconds = 0f,
            thinkingRunning = false,
            thinkingCount = 0,
            toolCount = 0,
            hookCount = 0,
            eventCount = 0,
            runningToolName = null,
            runningHookTitle = null,
            hasRunningStep = false,
            hasFailedStep = false,
            hasProcess = false,
        )
    }
}

@JvmName("extractAssistantProcessTimelineFromParts")
internal fun extractAssistantProcessTimeline(
    parts: List<ChatMessagePart>,
    isTurnActive: Boolean = true,
): AssistantProcessTimeline = extractAssistantProcessTimeline(parts.groupMessageParts(), isTurnActive)

internal fun extractAssistantProcessTimeline(
    blocks: List<MessagePartBlock>,
    isTurnActive: Boolean = true,
): AssistantProcessTimeline =
    extractTurnProcessTimeline(listOf(TurnTimelineSource.Assistant("", blocks)), isTurnActive = isTurnActive)

// 从同回合多条助手消息与续跑事件汇总统一时间线：
// - 全部 ThinkingBlock 合并为单一有序条目流；
// - 折入的同回合 GOAL / SAME_RUN 事件以 EventMarker 呈现（点开看全文，零信息丢失）；
// - 位于最后一个过程/事件之前的正文以 ProseMarker 标记因果顺序；
// - isTurnActive == false（已结束/异常中断的历史回合）强制冻结运行态，杜绝空闲历史消息永久脉冲与卡死「思考中」；
// - 同类步骤按回合级出现序号生成稳定 key，零跨帧槽位漂移。
internal fun extractTurnProcessTimeline(
    sources: List<TurnTimelineSource>,
    isTurnActive: Boolean = true,
): AssistantProcessTimeline {
    if (sources.isEmpty()) return AssistantProcessTimeline.Empty

    // 先展平为统一项序列，定位最后一个过程/事件下标，保证尾后纯正文不产生多余 ProseMarker。
    val flatItems = buildList {
        sources.forEach { src ->
            when (src) {
                is TurnTimelineSource.Assistant -> src.blocks.forEach { add(it) }
                is TurnTimelineSource.IntraTurnEvent -> add(src)
            }
        }
    }
    val lastProcessIndex = flatItems.indexOfLast {
        it is MessagePartBlock.ThinkingBlock || it is TurnTimelineSource.IntraTurnEvent
    }
    if (lastProcessIndex < 0) return AssistantProcessTimeline.Empty

    val entries = mutableListOf<ProcessTimelineEntry>()
    val allProcessParts = mutableListOf<ChatMessagePart>()
    var thinkOrd = 0
    var proseOrd = 0
    var eventOrd = 0
    val toolOrd = HashMap<String, Int>()
    val hookOrd = HashMap<String, Int>()
    val imgOrd = HashMap<String, Int>()

    var thinkingSeconds = 0f
    var thinkingRunning = false
    var thinkingCount = 0
    var toolCount = 0
    var hookCount = 0
    var eventCount = 0
    var runningToolName: String? = null
    var runningHookTitle: String? = null
    var hasFailedStep = false
    val pendingProse = mutableListOf<String>()

    fun flushProseMarker() {
        if (pendingProse.isEmpty()) return
        val preview = formatProseMarkerPreview(pendingProse.joinToString(" "))
        pendingProse.clear()
        if (preview.isNotEmpty()) {
            entries.add(ProcessTimelineEntry.ProseMarker(preview = preview, key = "prose:${proseOrd++}"))
        }
    }

    flatItems.forEachIndexed { flatIndex, item ->
        when (item) {
            is MessagePartBlock.ThinkingBlock -> {
                flushProseMarker()
                allProcessParts.addAll(item.steps)
                for (step in item.steps) {
                    when (step) {
                        is ChatMessagePart.Thinking -> {
                            thinkingCount++
                            if (step.finishedAt == null) {
                                if (isTurnActive) thinkingRunning = true
                            } else if (step.createdAt > 0L) {
                                thinkingSeconds += ((step.finishedAt!! - step.createdAt) / 1000f).coerceAtLeast(0f)
                            }
                        }
                        is ChatMessagePart.Tool -> {
                            toolCount++
                            val st = step.effectiveStatus()
                            if (isTurnActive && st.isForegroundActive) {
                                runningToolName = step.name
                            } else if (st.isErrorLike || st.isInterruptedLike) {
                                hasFailedStep = true
                            }
                        }
                        is ChatMessagePart.Hook -> {
                            hookCount++
                            if (isTurnActive && step.running) {
                                runningHookTitle = step.title.ifBlank { step.hookId }
                            } else if (step.status == "failed" || step.status == "blocked") {
                                hasFailedStep = true
                            }
                        }
                        else -> Unit
                    }
                }
                val chain = pairToolImages(item.steps)
                chain.forEach { chainStep ->
                    val stableKey = when (chainStep) {
                        is ChainStep.Think -> "think:${thinkOrd++}"
                        is ChainStep.Tool -> {
                            val ord = toolOrd[chainStep.part.name] ?: 0
                            toolOrd[chainStep.part.name] = ord + 1
                            "tool:${chainStep.part.name}:$ord"
                        }
                        is ChainStep.Hook -> {
                            val id = "${chainStep.part.hookId}:${chainStep.part.stage}"
                            val ord = hookOrd[id] ?: 0
                            hookOrd[id] = ord + 1
                            "hook:$id:$ord"
                        }
                        is ChainStep.StandaloneImage -> {
                            val ord = imgOrd[chainStep.part.url] ?: 0
                            imgOrd[chainStep.part.url] = ord + 1
                            "img:${chainStep.part.url}:$ord"
                        }
                    }
                    entries.add(ProcessTimelineEntry.Step(step = chainStep, key = stableKey))
                }
            }
            is TurnTimelineSource.IntraTurnEvent -> {
                flushProseMarker()
                eventCount++
                val body = item.message.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }
                entries.add(
                    ProcessTimelineEntry.EventMarker(
                        source = item.message.source,
                        receiptPlacement = item.message.receiptPlacement,
                        preview = formatProseMarkerPreview(body),
                        body = body,
                        key = "event:${item.message.id}:${eventOrd++}",
                    ),
                )
            }
            is MessagePartBlock.ContentBlock -> {
                if (flatIndex < lastProcessIndex) {
                    val part = item.part
                    if (part is ChatMessagePart.Text && part.content.isNotBlank()) {
                        pendingProse.add(part.content)
                    }
                }
            }
        }
    }

    val hasProcess = entries.any { it is ProcessTimelineEntry.Step || it is ProcessTimelineEntry.EventMarker }
    if (!hasProcess) return AssistantProcessTimeline.Empty

    val latestActivity = resolveTimelineActivity(
        allSteps = allProcessParts,
        isTurnActive = isTurnActive,
        thinkingRunning = thinkingRunning,
        thinkingSeconds = thinkingSeconds,
        toolCount = toolCount,
        hookCount = hookCount,
    )
    return AssistantProcessTimeline(
        entries = entries,
        activity = latestActivity,
        thinkingSeconds = thinkingSeconds,
        thinkingRunning = thinkingRunning,
        thinkingCount = thinkingCount,
        toolCount = toolCount,
        hookCount = hookCount,
        eventCount = eventCount,
        runningToolName = runningToolName,
        runningHookTitle = runningHookTitle,
        hasRunningStep = isTurnActive && (runningToolName != null || runningHookTitle != null || thinkingRunning),
        hasFailedStep = hasFailedStep,
        hasProcess = true,
    )
}

private fun resolveTimelineActivity(
    allSteps: List<ChatMessagePart>,
    isTurnActive: Boolean,
    thinkingRunning: Boolean,
    thinkingSeconds: Float,
    toolCount: Int,
    hookCount: Int,
): SegmentActivity {
    if (isTurnActive) {
        for (index in allSteps.indices.reversed()) {
            when (val step = allSteps[index]) {
                is ChatMessagePart.Tool -> {
                    val st = step.effectiveStatus()
                    if (st.isForegroundActive) {
                        return SegmentActivity.Tooling(step.name, st, step.arguments.toByteArray().size)
                    }
                }
                is ChatMessagePart.Hook -> if (step.running) return SegmentActivity.Hooking(step.title.ifBlank { step.hookId })
                else -> Unit
            }
        }
        if (thinkingRunning) return SegmentActivity.Thinking
    }
    return SegmentActivity.Done(thinkingSeconds, toolCount, hookCount)
}

internal fun formatProseMarkerPreview(raw: String): String {
    val collapsed = raw
        .replace('\r', ' ')
        .replace('\n', ' ')
        .trim()
        .replace(WhitespaceRegex, " ")
    if (collapsed.isEmpty()) return ""
    return if (collapsed.length <= ProseMarkerMaxChars) {
        collapsed
    } else {
        collapsed.take(ProseMarkerMaxChars - 1).trimEnd() + "…"
    }
}

// 底抽屉时间线竖线连接判定：相邻带图标步骤连接，遇 ProseMarker 或 StandaloneImage 自然断开。
internal fun List<ProcessTimelineEntry>.timelineLinksAt(index: Int): StepTimelineLinks {
    val current = (getOrNull(index) as? ProcessTimelineEntry.Step)?.step ?: return StepTimelineLinks()
    if (!current.hasTimelineNode()) return StepTimelineLinks()
    val prevHasNode = (getOrNull(index - 1) as? ProcessTimelineEntry.Step)?.step?.hasTimelineNode() == true
    val nextHasNode = (getOrNull(index + 1) as? ProcessTimelineEntry.Step)?.step?.hasTimelineNode() == true
    return StepTimelineLinks(above = prevHasNode, below = nextHasNode)
}

// 统一摘要文案：执行过程底抽屉头部使用（零原始 JSON、零 Emoji）。
@Composable
internal fun processTimelineLabel(timeline: AssistantProcessTimeline): String = when (val act = timeline.activity) {
    SegmentActivity.Thinking -> stringResource(R.string.chat_process_thinking)
    is SegmentActivity.Tooling -> when (act.status) {
        ToolCallStatus.STREAMING_ARGS -> if (act.argsBytes > 0) {
            stringResource(R.string.chat_process_tooling_streaming_bytes, act.name, formatToolArgBytes(act.argsBytes))
        } else {
            stringResource(R.string.chat_process_tooling_streaming, act.name)
        }
        ToolCallStatus.AWAITING_APPROVAL -> stringResource(R.string.chat_process_tooling_approval, act.name)
        else -> stringResource(R.string.chat_process_tooling, act.name)
    }
    is SegmentActivity.Hooking -> stringResource(R.string.chat_process_hooking, act.title)
    is SegmentActivity.Done -> {
        if (timeline.thinkingCount == 0 && act.tools == 0 && act.hooks == 0 && timeline.eventCount > 0) {
            stringResource(R.string.chat_process_done_events, timeline.eventCount)
        } else {
            val base = when {
                timeline.thinkingCount == 0 && act.tools > 0 && act.hooks > 0 ->
                    stringResource(R.string.chat_process_done_tools_only_hooks, act.tools, act.hooks)
                timeline.thinkingCount == 0 && act.tools > 0 ->
                    stringResource(R.string.chat_process_done_tools_only, act.tools)
                act.hooks > 0 && act.tools == 0 && timeline.thinkingCount == 0 ->
                    stringResource(R.string.chat_process_done_hooks, act.hooks)
                act.hooks > 0 && act.tools > 0 ->
                    stringResource(R.string.chat_process_done_tools_hooks, act.seconds, act.tools, act.hooks)
                act.hooks > 0 ->
                    stringResource(R.string.chat_process_done_thinking_hooks, act.seconds, act.hooks)
                act.tools > 0 ->
                    stringResource(R.string.chat_process_done_tools, act.seconds, act.tools)
                else ->
                    stringResource(R.string.chat_process_done_thinking, act.seconds)
            }
            if (timeline.eventCount > 0) {
                stringResource(R.string.chat_process_done_with_events, base, timeline.eventCount)
            } else {
                base
            }
        }
    }
}

// 回合顶栏右侧紧凑「流程」胶囊文案（360dp 窄屏与 1.3x 字体下不挤压头像与名称）。
@Composable
internal fun turnProcessPillLabel(timeline: AssistantProcessTimeline): String = when (val act = timeline.activity) {
    SegmentActivity.Thinking -> stringResource(R.string.chat_process_pill_thinking)
    is SegmentActivity.Tooling -> when (act.status) {
        ToolCallStatus.STREAMING_ARGS -> stringResource(R.string.chat_process_pill_tooling_streaming, act.name)
        ToolCallStatus.AWAITING_APPROVAL -> stringResource(R.string.chat_process_pill_tooling_approval, act.name)
        else -> stringResource(R.string.chat_process_pill_tooling, act.name)
    }
    is SegmentActivity.Hooking -> stringResource(R.string.chat_process_pill_hooking, act.title)
    is SegmentActivity.Done -> {
        val totalNonThinking = act.tools + act.hooks + timeline.eventCount
        when {
            timeline.thinkingCount == 0 && act.tools == 0 && act.hooks == 0 && timeline.eventCount > 0 ->
                stringResource(R.string.chat_process_pill_done_events, timeline.eventCount)
            timeline.eventCount > 0 && (act.tools > 0 || act.hooks > 0) ->
                stringResource(R.string.chat_process_pill_done_events, timeline.thinkingCount + totalNonThinking)
            timeline.thinkingCount == 0 && act.tools > 0 && act.hooks > 0 ->
                stringResource(R.string.chat_process_pill_done_tools_hooks, act.tools, act.hooks)
            timeline.thinkingCount == 0 && act.tools > 0 ->
                stringResource(R.string.chat_process_pill_done_tools_only, act.tools)
            timeline.thinkingCount == 0 && act.hooks > 0 ->
                stringResource(R.string.chat_process_pill_done_hooks, act.hooks)
            act.hooks > 0 && act.tools > 0 ->
                stringResource(R.string.chat_process_pill_done_events, timeline.thinkingCount + totalNonThinking)
            act.hooks > 0 ->
                stringResource(R.string.chat_process_pill_done_thinking_hooks, act.seconds, act.hooks)
            act.tools > 0 ->
                stringResource(R.string.chat_process_pill_done_tools, act.seconds, act.tools)
            timeline.eventCount > 0 ->
                stringResource(R.string.chat_process_pill_done_thinking_events, act.seconds, timeline.eventCount)
            else ->
                stringResource(R.string.chat_process_pill_done_thinking, act.seconds)
        }
    }
}

// 统一图标选择：只用 AppIcons.*，严禁 Unicode Emoji。
internal fun processTimelineIcon(timeline: AssistantProcessTimeline): ImageVector = when (val act = timeline.activity) {
    is SegmentActivity.Tooling -> AppIcons.Settings_Mcp
    is SegmentActivity.Hooking -> AppIcons.Settings_Tools
    SegmentActivity.Thinking -> AppIcons.Model_Thinking
    is SegmentActivity.Done -> when {
        timeline.thinkingCount == 0 && act.tools > 0 -> AppIcons.Settings_Mcp
        timeline.thinkingCount == 0 && act.hooks > 0 -> AppIcons.Settings_Tools
        timeline.thinkingCount == 0 && timeline.eventCount > 0 -> AppIcons.Model_TagArrow
        else -> AppIcons.Model_Thinking
    }
}

internal fun formatToolArgBytes(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    else -> String.format("%.1f KB", bytes / 1024f)
}
