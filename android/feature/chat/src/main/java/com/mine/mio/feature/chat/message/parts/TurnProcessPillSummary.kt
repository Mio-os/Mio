package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.model.ToolCallStatus
import com.mine.mio.feature.chat.R

// 顶栏「流程」胶囊专属轻量活动态：
// 彻底剥离 Thinking.content 全文与 Tool.argsBytes 逐字节计数，确保纯思考 50ms 增量与工具参数流式拼装期间
// 胶囊摘要保持结构等值，不触发 TurnHeader 与整屏 MessageListBody 无效重组。
@Immutable
internal sealed interface PillActivity {
    data object Thinking : PillActivity
    data class Tooling(val name: String, val status: ToolCallStatus) : PillActivity
    data class Hooking(val title: String) : PillActivity
    data class Done(val seconds: Float, val tools: Int, val hooks: Int) : PillActivity
}

// 顶栏「流程」胶囊只读摘要：仅包含决定胶囊显隐、图标、文案、脉冲态与失败色的最小标量集合。
@Immutable
internal data class TurnProcessPillSummary(
    val hasProcess: Boolean,
    val hasRunningStep: Boolean,
    val hasFailedStep: Boolean,
    val activity: PillActivity,
    val thinkingCount: Int,
    val eventCount: Int,
) {
    companion object {
        val Empty = TurnProcessPillSummary(
            hasProcess = false,
            hasRunningStep = false,
            hasFailedStep = false,
            activity = PillActivity.Done(seconds = 0f, tools = 0, hooks = 0),
            thinkingCount = 0,
            eventCount = 0,
        )
    }
}

internal fun AssistantProcessTimeline.toPillSummary(): TurnProcessPillSummary {
    if (!hasProcess) return TurnProcessPillSummary.Empty
    val pillActivity = when (val act = activity) {
        SegmentActivity.Thinking -> PillActivity.Thinking
        is SegmentActivity.Tooling -> PillActivity.Tooling(name = act.name, status = act.status)
        is SegmentActivity.Hooking -> PillActivity.Hooking(title = act.title)
        is SegmentActivity.Done -> PillActivity.Done(seconds = act.seconds, tools = act.tools, hooks = act.hooks)
    }
    return TurnProcessPillSummary(
        hasProcess = true,
        hasRunningStep = hasRunningStep,
        hasFailedStep = hasFailedStep,
        activity = pillActivity,
        thinkingCount = thinkingCount,
        eventCount = eventCount,
    )
}

@Composable
internal fun turnProcessPillLabel(summary: TurnProcessPillSummary): String = when (val act = summary.activity) {
    PillActivity.Thinking -> stringResource(R.string.chat_process_pill_thinking)
    is PillActivity.Tooling -> when (act.status) {
        ToolCallStatus.STREAMING_ARGS -> stringResource(R.string.chat_process_pill_tooling_streaming, act.name)
        ToolCallStatus.AWAITING_APPROVAL -> stringResource(R.string.chat_process_pill_tooling_approval, act.name)
        else -> stringResource(R.string.chat_process_pill_tooling, act.name)
    }
    is PillActivity.Hooking -> stringResource(R.string.chat_process_pill_hooking, act.title)
    is PillActivity.Done -> {
        val totalNonThinking = act.tools + act.hooks + summary.eventCount
        when {
            summary.thinkingCount == 0 && act.tools == 0 && act.hooks == 0 && summary.eventCount > 0 ->
                stringResource(R.string.chat_process_pill_done_events, summary.eventCount)
            summary.eventCount > 0 && (act.tools > 0 || act.hooks > 0) ->
                stringResource(R.string.chat_process_pill_done_events, summary.thinkingCount + totalNonThinking)
            summary.thinkingCount == 0 && act.tools > 0 && act.hooks > 0 ->
                stringResource(R.string.chat_process_pill_done_tools_hooks, act.tools, act.hooks)
            summary.thinkingCount == 0 && act.tools > 0 ->
                stringResource(R.string.chat_process_pill_done_tools_only, act.tools)
            summary.thinkingCount == 0 && act.hooks > 0 ->
                stringResource(R.string.chat_process_pill_done_hooks, act.hooks)
            act.hooks > 0 && act.tools > 0 ->
                stringResource(R.string.chat_process_pill_done_events, summary.thinkingCount + totalNonThinking)
            act.hooks > 0 ->
                stringResource(R.string.chat_process_pill_done_thinking_hooks, act.seconds, act.hooks)
            act.tools > 0 ->
                stringResource(R.string.chat_process_pill_done_tools, act.seconds, act.tools)
            summary.eventCount > 0 ->
                stringResource(R.string.chat_process_pill_done_thinking_events, act.seconds, summary.eventCount)
            else ->
                stringResource(R.string.chat_process_pill_done_thinking, act.seconds)
        }
    }
}

internal fun processPillIcon(summary: TurnProcessPillSummary): ImageVector = when (val act = summary.activity) {
    is PillActivity.Tooling -> AppIcons.Settings_Mcp
    is PillActivity.Hooking -> AppIcons.Settings_Tools
    PillActivity.Thinking -> AppIcons.Model_Thinking
    is PillActivity.Done -> when {
        summary.thinkingCount == 0 && act.tools > 0 -> AppIcons.Settings_Mcp
        summary.thinkingCount == 0 && act.hooks > 0 -> AppIcons.Settings_Tools
        summary.thinkingCount == 0 && summary.eventCount > 0 -> AppIcons.Model_TagArrow
        else -> AppIcons.Model_Thinking
    }
}
