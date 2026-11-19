package com.mine.minechat.feature.chat.message.parts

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
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.LocalListAnchor
import com.mine.minechat.feature.chat.message.rememberReadingToken
import com.mine.minechat.feature.chat.message.trackReadBlock
import com.mine.minechat.feature.chat.message.restoredExpansion
import com.mine.minechat.feature.chat.message.rememberReadExpansion
import com.mine.minechat.feature.chat.message.rememberStreamEntryScope
import com.mine.minechat.feature.chat.message.streamBlockEntry
import dev.chrisbanes.haze.HazeState

// 过程折叠行（新 UI 2026-11-08 用户拍板）：一条「思考-工具-思考」连续段 = 一行，默认折叠、
// 点开平铺段内思考行/工具行（行内可再展开，两层互不联动）；正文/成果一律不折、不经此组件。
// 旧思考卡/盒头卡保留待观感确认后统一退役，本组件是新渲染路径的唯一过程形态。

// 折叠行运行呼吸参数（同 ToolStep 既有观感）
private const val FoldRunningAlphaMin = 0.35f
private const val FoldRunningPulseMillis = 900
private val FoldStepSpacing = 2.dp

// 段活动（头部文案/图标的数据源）：running 工具 > 未完思考 > 完成定格
internal sealed interface SegmentActivity {
    data object Thinking : SegmentActivity
    data class Tooling(val name: String) : SegmentActivity
    data class Done(val seconds: Float, val tools: Int) : SegmentActivity
}

// 段活动推导（纯函数）：最后一个 running 工具优先，其次未完成思考，否则按思考时长定格
internal fun segmentActivityOf(steps: List<ChatMessagePart>): SegmentActivity {
    var firstThinking: ChatMessagePart.Thinking? = null
    var lastThinking: ChatMessagePart.Thinking? = null
    var thinking = false
    var toolCount = 0
    for (index in steps.indices.reversed()) {
        when (val step = steps[index]) {
            is ChatMessagePart.Tool -> {
                if (step.running) return SegmentActivity.Tooling(step.name)
                toolCount++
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
    return SegmentActivity.Done(seconds, toolCount)
}

// 渲染步稳定 key（段展开状态不错位；同 ThinkingBlock.stepKey 口径）
private fun stepKeyOf(step: ChainStep): String = when (step) {
    is ChainStep.Think -> "thinking_${step.part.createdAt}"
    is ChainStep.Tool -> "tool_${step.part.name}_${step.part.arguments.hashCode()}"
    is ChainStep.StandaloneImage -> "image_${step.part.url}"
}

// 过程折叠行：头部（图标+实时文案+箭头）+ RevealBox 段内容（思考行/工具行平铺）
@Composable
internal fun ProcessFoldRow(
    steps: List<ChatMessagePart>,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    val initialExpansion = restoredExpansion(-1) ?: false
    var expanded by rememberSaveable { mutableStateOf(initialExpansion) }
    rememberReadExpansion(-1, expanded)
    // 只有用户点过才算读位（saveable 恢复的展开不阻塞流式跟随）
    var userToggled by remember { mutableStateOf(false) }
    rememberReadingToken(active = expanded && userToggled, listAnchor = LocalListAnchor.current, detachFollow = false)
    val revealFollow = rememberManualRevealFollow()
    val activity = remember(steps) { segmentActivityOf(steps) }
    Column(modifier = modifier.fillMaxWidth().trackReadBlock(-1)) {
        FoldHeader(
            activity = activity,
            expanded = expanded,
            onToggle = {
                if (!expanded) revealFollow.open()
                userToggled = true
                expanded = !expanded
            },
        )
        steps.filterIsInstance<ChatMessagePart.Tool>().filter { it.name == "generate_video" && !it.running }.forEach {
            VideoTaskCard(it.content)
        }
        steps.filterIsInstance<ChatMessagePart.Tool>().filter { it.name == "generate_image_advanced" && !it.running }.forEach {
            ComfyImageTaskCard(it.content)
        }
        RevealBox(visible = expanded, releaseWhenClosed = true, follow = revealFollow) {
            ProcessSteps(steps, hazeState)
        }
    }
}

@Composable
private fun ProcessSteps(steps: List<ChatMessagePart>, hazeState: HazeState?) {
    val chain = remember(steps) { pairToolImages(steps) }
    val entry = rememberStreamEntryScope(steps)
    Column(Modifier.fillMaxWidth()) {
        chain.forEachIndexed { index, step ->
            val stepKey = stepKeyOf(step)
            key(stepKey) {
                val gap = if (index > 0) FoldStepSpacing else 0.dp
                Box(Modifier.streamBlockEntry(entry).padding(top = gap)) {
                    FoldStepItem(step, hazeState)
                }
            }
        }
    }
}

// 折叠行头部：图标随活动换（灯泡/MCP）、文案实时（正在思考/正在调用/已思考…）、运行中呼吸
@Composable
private fun FoldHeader(activity: SegmentActivity, expanded: Boolean, onToggle: () -> Unit) {
    val label = when (activity) {
        SegmentActivity.Thinking -> stringResource(R.string.chat_process_thinking)
        is SegmentActivity.Tooling -> stringResource(R.string.chat_process_tooling, activity.name)
        is SegmentActivity.Done -> if (activity.tools > 0) {
            stringResource(R.string.chat_process_done_tools, activity.seconds, activity.tools)
        } else {
            stringResource(R.string.chat_process_done_thinking, activity.seconds)
        }
    }
    val icon = if (activity is SegmentActivity.Tooling) AppIcons.Settings_Mcp else AppIcons.Model_Thinking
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp)
            .graphicsLayer { alpha = pulse?.value ?: 1f },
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
    MineChatTheme {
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
