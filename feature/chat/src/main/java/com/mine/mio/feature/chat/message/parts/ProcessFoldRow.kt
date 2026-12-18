package com.mine.mio.feature.chat.message.parts

import com.mine.mio.feature.chat.pipeline.ChainStep
import com.mine.mio.feature.chat.pipeline.pairToolImages
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.trackReadBlock
import com.mine.mio.feature.chat.message.restoredExpansion
import com.mine.mio.feature.chat.message.rememberReadExpansion
import dev.chrisbanes.haze.HazeState

// 过程折叠行（新 UI 2026-11-08 用户拍板）：一条「思考-工具-思考」连续段 = 一行，默认折叠、
// 点开平铺段内思考行/工具行（行内可再展开，两层互不联动）；正文/成果一律不折、不经此组件。
// 旧思考卡/盒头卡保留待观感确认后统一退役，本组件是新渲染路径的唯一过程形态。

// 折叠行运行呼吸参数（同 ToolStep 既有观感）
private const val FoldRunningAlphaMin = 0.35f
private const val FoldRunningPulseMillis = 900
private val FoldStepSpacing = 2.dp

// 段活动（头部文案/图标的数据源）：running 工具/钩子 > 未完思考 > 完成定格
internal sealed interface SegmentActivity {
    data object Thinking : SegmentActivity
    data class Tooling(val name: String) : SegmentActivity
    data class Hooking(val title: String) : SegmentActivity
    data class Done(val seconds: Float, val tools: Int, val hooks: Int = 0) : SegmentActivity
}

// 段活动推导（纯函数）：最后一个 running 工具/钩子优先，其次未完成思考，否则按思考时长与工具/钩子数定格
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

// 过程折叠行：头部（图标+实时文案+箭头）+ RevealBox 段内容（思考行/工具行平铺）
@Composable
internal fun ProcessFoldRow(
    steps: List<ChatMessagePart>,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    hazeState: HazeState? = config.hazeState,
    modifier: Modifier = Modifier,
) {
    val initialExpansion = restoredExpansion(-1) ?: false
    var expanded by rememberSaveable { mutableStateOf(initialExpansion) }
    rememberReadExpansion(-1, expanded)
    val anchor = com.mine.mio.feature.chat.message.LocalListAnchor.current
    val activity = remember(steps) { segmentActivityOf(steps) }
    val videoTools = remember(steps) {
        steps.filterIsInstance<ChatMessagePart.Tool>().filter { it.name == "generate_video" && !it.running }
    }
    val imageTools = remember(steps) {
        steps.filterIsInstance<ChatMessagePart.Tool>().filter { it.name == "generate_image_advanced" && !it.running }
    }
    Column(modifier = modifier.fillMaxWidth().trackReadBlock(-1)) {
        FoldHeader(
            activity = activity,
            expanded = expanded,
            onToggle = {
                val next = !expanded
                if (next) anchor?.onManualExpand()
                expanded = next
            },
        )
        videoTools.forEachIndexed { idx, tool ->
            key(tool.toolCallId?.takeIf(String::isNotBlank) ?: "video:$idx") {
                VideoTaskCard(tool.content)
            }
        }
        imageTools.forEachIndexed { idx, tool ->
            key(tool.toolCallId?.takeIf(String::isNotBlank) ?: "image:$idx") {
                ComfyImageTaskCard(tool.content)
            }
        }
        RevealBox(visible = expanded, releaseWhenClosed = true) {
            ProcessSteps(steps, config, hazeState)
        }
    }
}

@Composable
private fun ProcessSteps(steps: List<ChatMessagePart>, config: MessageDisplayConfig, hazeState: HazeState?) {
    val chain = remember(steps) { pairToolImages(steps) }
    Column(Modifier.fillMaxWidth()) {
        var thinkOrd = 0
        val toolOrd = HashMap<String, Int>()
        val hookOrd = HashMap<String, Int>()
        val imgOrd = HashMap<String, Int>()
        chain.forEachIndexed { index, step ->
            val stableKey: String = when (step) {
                is ChainStep.Think -> "think:${thinkOrd++}"
                is ChainStep.Tool -> {
                    val ord = toolOrd[step.part.name] ?: 0
                    toolOrd[step.part.name] = ord + 1
                    "tool:${step.part.name}:$ord"
                }
                is ChainStep.Hook -> {
                    val id = "${step.part.hookId}:${step.part.stage}"
                    val ord = hookOrd[id] ?: 0
                    hookOrd[id] = ord + 1
                    "hook:$id:$ord"
                }
                is ChainStep.StandaloneImage -> {
                    val ord = imgOrd[step.part.url] ?: 0
                    imgOrd[step.part.url] = ord + 1
                    "img:${step.part.url}:$ord"
                }
            }
            // 同类/同名步骤按各自出现序号保稳，前序增删或图片配对不引发后续步骤槽位偏移。
            key(stableKey) {
                val gap = if (index > 0) FoldStepSpacing else 0.dp
                FoldStepItem(
                    step = step,
                    stepIndex = index,
                    stepKey = stableKey,
                    config = config,
                    hazeState = hazeState,
                    timeline = chain.timelineLinksAt(index),
                    topSpacing = gap,
                )
            }
        }
    }
}

// 折叠行头部：图标随活动换（灯泡/MCP/钩子）、文案实时（正在思考/正在调用/正在执行/已完成…）、运行中呼吸
@Composable
private fun FoldHeader(activity: SegmentActivity, expanded: Boolean, onToggle: () -> Unit) {
    val label = when (activity) {
        SegmentActivity.Thinking -> stringResource(R.string.chat_process_thinking)
        is SegmentActivity.Tooling -> stringResource(R.string.chat_process_tooling, activity.name)
        is SegmentActivity.Hooking -> stringResource(R.string.chat_process_hooking, activity.title)
        is SegmentActivity.Done -> when {
            activity.hooks > 0 && activity.tools == 0 && activity.seconds == 0f ->
                stringResource(R.string.chat_process_done_hooks, activity.hooks)
            activity.hooks > 0 && activity.tools > 0 ->
                stringResource(R.string.chat_process_done_tools_hooks, activity.seconds, activity.tools, activity.hooks)
            activity.hooks > 0 ->
                stringResource(R.string.chat_process_done_thinking_hooks, activity.seconds, activity.hooks)
            activity.tools > 0 ->
                stringResource(R.string.chat_process_done_tools, activity.seconds, activity.tools)
            else ->
                stringResource(R.string.chat_process_done_thinking, activity.seconds)
        }
    }
    val icon = when {
        activity is SegmentActivity.Tooling -> AppIcons.Settings_Mcp
        activity is SegmentActivity.Hooking -> AppIcons.Settings_Tools
        activity is SegmentActivity.Done && activity.hooks > 0 && activity.tools == 0 && activity.seconds == 0f ->
            AppIcons.Settings_Tools
        else -> AppIcons.Model_Thinking
    }
    ProcessFoldHeader(label, icon, activity !is SegmentActivity.Done, expanded, onToggle)
}

@Composable
internal fun ProcessFoldHeader(
    label: String, icon: ImageVector, running: Boolean, expanded: Boolean, onToggle: () -> Unit,
) {
    val pulse = if (running) {
        val transition = rememberInfiniteTransition(label = "foldRunning")
        transition.animateFloat(
            initialValue = FoldRunningAlphaMin,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(FoldRunningPulseMillis, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "foldRunningAlpha",
        )
    } else {
        null
    }
    val pulseModifier = if (pulse != null) {
        Modifier.graphicsLayer { alpha = pulse.value }
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp)
            .then(pulseModifier),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(ChatPartsDimens.stepIconSize),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.textColors.tertiary,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(ChatPartsDimens.stepIconSize)
                .rotate(if (expanded) -90f else 90f),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ProcessFoldRowPreview() {
    MioTheme {
        Column(Modifier.padding(12.dp)) {
            ProcessFoldRow(
                steps = listOf(
                    ChatMessagePart.Thinking("先拆解一下问题……", createdAt = 1_700_000_000_000L, finishedAt = 1_700_000_004_500L),
                    ChatMessagePart.Tool("web_search", "搜索结果……"),
                ),
            )
        }
    }
}
