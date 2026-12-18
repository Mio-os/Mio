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
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.pipeline.ChainStep
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.pipeline.groupMessageParts
import com.mine.mio.feature.chat.pipeline.pairToolImages

// 打开执行过程底抽屉的回调通道（由 ChatScaffoldContent 单源下发，气泡触发行与悬浮执行胶囊共用）。
internal val LocalOpenProcessSheet = staticCompositionLocalOf<((String) -> Unit)?> { null }

private const val ProseMarkerMaxChars = 48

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
            is ChatMessagePart.Deliverable,
            -> true
        }
        if (visible) return true
    }
    return false
}

// 过程活动态（触发行 / 悬浮胶囊 / 抽屉顶栏共用数据源）：running 工具/钩子 > 未完思考 > 完成定格。
internal sealed interface SegmentActivity {
    data object Thinking : SegmentActivity
    data class Tooling(val name: String) : SegmentActivity
    data class Hooking(val title: String) : SegmentActivity
    data class Done(val seconds: Float, val tools: Int, val hooks: Int = 0) : SegmentActivity
}

// 过程活动推导（纯函数）：最后一个 running 工具/钩子优先，其次未完成思考，否则按思考时长与工具/钩子数定格。
internal fun segmentActivityOf(steps: List<ChatMessagePart>): SegmentActivity {
    var firstThinking: ChatMessagePart.Thinking? = null
    var lastThinking: ChatMessagePart.Thinking? = null
    var thinking = false
    var toolCount = 0
    var hookCount = 0
    for (index in steps.indices.reversed()) {
        when (val step = steps[index]) {
            is ChatMessagePart.Tool -> {
                if (step.running) return SegmentActivity.Tooling(step.name)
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

// 执行过程底抽屉时间线条目：统一收口整条助手消息的全部思考/工具/钩子步骤，并在交错回复处插入正文分隔标记。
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
}

// 整条助手消息的统一执行过程快照（跨交错 prose -> tool -> prose 全部归口）。
@Immutable
internal data class AssistantProcessTimeline(
    val entries: List<ProcessTimelineEntry>,
    val activity: SegmentActivity,
    val thinkingSeconds: Float,
    val thinkingRunning: Boolean,
    val thinkingCount: Int,
    val toolCount: Int,
    val hookCount: Int,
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
            runningToolName = null,
            runningHookTitle = null,
            hasRunningStep = false,
            hasFailedStep = false,
            hasProcess = false,
        )
    }
}

// 悬浮实时执行胶囊的唯一真源目标：仅在「生成中 + 末尾助手消息 + 有过程步骤 + 尚无可见正文」时非空。
@Immutable
internal data class LiveProcessTarget(
    val messageId: String,
    val timeline: AssistantProcessTimeline,
)

internal fun resolveLiveProcessTarget(
    generating: Boolean,
    messages: List<ChatMessage>,
    preparedMessages: Map<String, PreparedMessage> = emptyMap(),
    newerCount: Int = 0,
): LiveProcessTarget? {
    if (!generating || newerCount > 0) return null
    val last = messages.lastOrNull() ?: return null
    if (last.role != ChatRole.Assistant || last.parts.isEmpty()) return null
    val prepared = preparedMessages[last.id]
    val renderParts = prepared?.parts ?: last.parts
    if (hasVisibleAssistantBody(renderParts)) return null
    val blocks = prepared?.blocks ?: renderParts.groupMessageParts()
    val timeline = extractAssistantProcessTimeline(blocks)
    if (!timeline.hasProcess) return null
    return LiveProcessTarget(messageId = last.id, timeline = timeline)
}

@JvmName("extractAssistantProcessTimelineFromParts")
internal fun extractAssistantProcessTimeline(parts: List<ChatMessagePart>): AssistantProcessTimeline =
    extractAssistantProcessTimeline(parts.groupMessageParts())

// 从分组后的 blocks 汇总整条助手消息的统一时间线：
// - 全部 ThinkingBlock 合并为一个有序条目流；
// - 位于最后一个过程块之前的正文块以 ProseMarker 标记因果顺序；
// - 同类步骤按消息级出现序号生成稳定 key，零跨帧槽位漂移。
internal fun extractAssistantProcessTimeline(
    blocks: List<MessagePartBlock>,
): AssistantProcessTimeline {
    val lastProcessIndex = blocks.indexOfLast { it is MessagePartBlock.ThinkingBlock }
    if (lastProcessIndex < 0) return AssistantProcessTimeline.Empty

    val entries = mutableListOf<ProcessTimelineEntry>()
    val allProcessParts = mutableListOf<ChatMessagePart>()
    var thinkOrd = 0
    var proseOrd = 0
    val toolOrd = HashMap<String, Int>()
    val hookOrd = HashMap<String, Int>()
    val imgOrd = HashMap<String, Int>()

    var thinkingSeconds = 0f
    var thinkingRunning = false
    var thinkingCount = 0
    var toolCount = 0
    var hookCount = 0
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

    blocks.forEachIndexed { blockIndex, block ->
        when (block) {
            is MessagePartBlock.ThinkingBlock -> {
                flushProseMarker()
                allProcessParts.addAll(block.steps)
                for (step in block.steps) {
                    when (step) {
                        is ChatMessagePart.Thinking -> {
                            thinkingCount++
                            if (step.finishedAt == null) {
                                thinkingRunning = true
                            } else if (step.createdAt > 0L) {
                                thinkingSeconds += ((step.finishedAt!! - step.createdAt) / 1000f).coerceAtLeast(0f)
                            }
                        }
                        is ChatMessagePart.Tool -> {
                            toolCount++
                            if (step.running) runningToolName = step.name
                        }
                        is ChatMessagePart.Hook -> {
                            hookCount++
                            if (step.running) {
                                runningHookTitle = step.title.ifBlank { step.hookId }
                            } else if (step.status == "failed" || step.status == "blocked") {
                                hasFailedStep = true
                            }
                        }
                        else -> Unit
                    }
                }
                val chain = pairToolImages(block.steps)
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
            is MessagePartBlock.ContentBlock -> {
                if (blockIndex < lastProcessIndex) {
                    val part = block.part
                    if (part is ChatMessagePart.Text && part.content.isNotBlank()) {
                        pendingProse.add(part.content)
                    }
                }
            }
        }
    }

    val hasProcess = entries.any { it is ProcessTimelineEntry.Step }
    if (!hasProcess) return AssistantProcessTimeline.Empty

    val latestActivity = resolveTimelineActivity(
        allSteps = allProcessParts,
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
        runningToolName = runningToolName,
        runningHookTitle = runningHookTitle,
        hasRunningStep = runningToolName != null || runningHookTitle != null || thinkingRunning,
        hasFailedStep = hasFailedStep,
        hasProcess = true,
    )
}

private fun resolveTimelineActivity(
    allSteps: List<ChatMessagePart>,
    thinkingRunning: Boolean,
    thinkingSeconds: Float,
    toolCount: Int,
    hookCount: Int,
): SegmentActivity {
    for (index in allSteps.indices.reversed()) {
        when (val step = allSteps[index]) {
            is ChatMessagePart.Tool -> if (step.running) return SegmentActivity.Tooling(step.name)
            is ChatMessagePart.Hook -> if (step.running) return SegmentActivity.Hooking(step.title.ifBlank { step.hookId })
            else -> Unit
        }
    }
    if (thinkingRunning) return SegmentActivity.Thinking
    return SegmentActivity.Done(thinkingSeconds, toolCount, hookCount)
}

internal fun formatProseMarkerPreview(raw: String): String {
    val collapsed = raw
        .replace('\r', ' ')
        .replace('\n', ' ')
        .trim()
        .replace(Regex("\\s+"), " ")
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

// 统一摘要文案：复用于气泡顶触发行、底部悬浮胶囊与执行过程抽屉头部（零原始 JSON、零 Emoji）。
@Composable
internal fun processTimelineLabel(timeline: AssistantProcessTimeline): String = when (val act = timeline.activity) {
    SegmentActivity.Thinking -> stringResource(R.string.chat_process_thinking)
    is SegmentActivity.Tooling -> stringResource(R.string.chat_process_tooling, act.name)
    is SegmentActivity.Hooking -> stringResource(R.string.chat_process_hooking, act.title)
    is SegmentActivity.Done -> when {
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
}

// 统一图标选择：只用 AppIcons.*，严禁 Unicode Emoji。
internal fun processTimelineIcon(timeline: AssistantProcessTimeline): ImageVector = when (val act = timeline.activity) {
    is SegmentActivity.Tooling -> AppIcons.Settings_Mcp
    is SegmentActivity.Hooking -> AppIcons.Settings_Tools
    SegmentActivity.Thinking -> AppIcons.Model_Thinking
    is SegmentActivity.Done -> when {
        timeline.thinkingCount == 0 && act.tools > 0 -> AppIcons.Settings_Mcp
        timeline.thinkingCount == 0 && act.hooks > 0 -> AppIcons.Settings_Tools
        else -> AppIcons.Model_Thinking
    }
}
