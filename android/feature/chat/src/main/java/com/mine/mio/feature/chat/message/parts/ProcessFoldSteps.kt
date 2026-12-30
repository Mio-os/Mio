package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.chat.pipeline.ChainStep
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ToolCallStatus
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.ListTouchFlag
import com.mine.mio.feature.chat.message.parts.richtext.LocalContentDocumentKey
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

// 过程折叠行展开后的段内行（第二层折叠）：思考行点开看全文、工具行点开看参数/结果/diff/回显图。
// 行骨架复用 ThinkingStepRow；工具详情从旧底部弹窗改为行内展开（内容组件全复用）。

internal fun ChainStep.hasTimelineNode(): Boolean =
    this is ChainStep.Think || this is ChainStep.Tool || this is ChainStep.Hook

// 相邻带图标步骤（思考/工具）之间连接竖线；单步或遇无图标独立图片自然断开。
internal fun List<ChainStep>.timelineLinksAt(index: Int): StepTimelineLinks {
    if (index !in indices || !this[index].hasTimelineNode()) return StepTimelineLinks()
    return StepTimelineLinks(
        above = index > 0 && this[index - 1].hasTimelineNode(),
        below = index < lastIndex && this[index + 1].hasTimelineNode(),
    )
}

// 段内行分派：思考 → FoldThinkRow、工具 → FoldToolRow、无主图防御 → 独立图片
@Composable
internal fun FoldStepItem(
    step: ChainStep,
    stepIndex: Int = 0,
    stepKey: String = "step:$stepIndex",
    config: MessageDisplayConfig = MessageDisplayConfig(),
    hazeState: HazeState? = config.hazeState,
    timeline: StepTimelineLinks = StepTimelineLinks(),
    topSpacing: Dp = 0.dp,
) {
    when (step) {
        is ChainStep.Think -> FoldThinkRow(step.part, stepKey, config, hazeState, timeline, topSpacing)
        is ChainStep.Tool -> FoldToolRow(step.part, step.images, hazeState, timeline, topSpacing)
        is ChainStep.Hook -> FoldHookRow(step.part, timeline, topSpacing)
        is ChainStep.StandaloneImage -> Box(Modifier.padding(top = topSpacing)) { ImageAttachment(step.part.url) }
    }
}

// 思考行：灯泡 + 耗时（运行中实时跳动）+ 点开思考全文（与正文同构的增量 Markdown 渲染）
@Composable
private fun FoldThinkRow(
    part: ChatMessagePart.Thinking,
    stepKey: String,
    config: MessageDisplayConfig,
    hazeState: HazeState?,
    timeline: StepTimelineLinks,
    topSpacing: Dp,
) {
    val loading = LocalBodyStreaming.current && part.finishedAt == null
    var seconds by remember(part.createdAt) { mutableFloatStateOf(initialFoldSeconds(part)) }
    LaunchedEffect(loading, part.createdAt, part.finishedAt) {
        if (loading) {
            if (part.createdAt <= 0L) {
                seconds = 0f
                return@LaunchedEffect
            }
            while (isActive) {
                seconds = (System.currentTimeMillis() - part.createdAt).coerceAtLeast(0L) / 1000f
                delay(50)
            }
        } else {
            seconds = initialFoldSeconds(part)
        }
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val baseDocKey = LocalContentDocumentKey.current
    val thinkDocKey = remember(baseDocKey, stepKey) { "${baseDocKey ?: "thinking"}:$stepKey" }
    ThinkingStepRow(
        icon = {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Thinking),
                contentDescription = null,
                tint = MaterialTheme.styleColors.colorScheme.secondary,
                modifier = Modifier.size(ChatPartsDimens.stepIconSize),
            )
        },
        label = {
            Text(
                text = stringResource(R.string.chat_thinking_seconds, seconds),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.textColors.tertiary,
            )
        },
        extra = null,
        expanded = expanded,
        onExpandedChange = { expanded = it },
        contentVisible = expanded,
        releaseWhenClosed = true,
        timeline = timeline,
        topSpacing = topSpacing,
        content = {
            CompositionLocalProvider(
                LocalContentDocumentKey provides thinkDocKey,
                LocalBodyStreaming provides loading,
            ) {
                ReasoningContent(
                    content = part.content,
                    config = config,
                    hazeState = hazeState,
                )
            }
        },
    )
}

// 工具行：MCP 图标 + 工具名 + 紧凑状态徽章（+ diff 徽章）+ 点开实时入参/结果/diff/回显图（行内，不开弹窗）
@Composable
private fun FoldToolRow(
    part: ChatMessagePart.Tool,
    images: List<ChatMessagePart.Image>,
    hazeState: HazeState?,
    timeline: StepTimelineLinks,
    topSpacing: Dp,
) {
    val status = part.effectiveStatus()
    val diffResult = com.mine.mio.core.contentui.rememberStablePrepared<LoadedToolDiff>(
        ownerKey = part.toolCallId ?: part.name,
        part.name, part.arguments, status,
        enabled = status != ToolCallStatus.STREAMING_ARGS && isDiffTool(part.name),
        prepare = { LoadedToolDiff(loadToolDiff(part.name, part.arguments)) },
    )
    val diff = diffResult?.value
    var expanded by rememberSaveable { mutableStateOf(false) }
    val statusLabel = toolStatusBadgeText(status, part.arguments)
    val iconTint = when {
        status.isActive -> MaterialTheme.styleColors.colorScheme.primary
        status.isErrorLike -> MaterialTheme.textColors.danger
        else -> MaterialTheme.styleColors.colorScheme.onSurfaceVariant
    }
    val labelColor = when {
        status.isActive -> MaterialTheme.styleColors.colorScheme.primary
        status.isErrorLike -> MaterialTheme.textColors.danger
        else -> MaterialTheme.textColors.secondary
    }
    ThinkingStepRow(
        icon = {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.SettingsMcp),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(ChatPartsDimens.stepIconSize),
            )
        },
        label = {
            Text(
                text = stringResource(R.string.chat_tool_prefix, part.name),
                style = MaterialTheme.typography.titleSmall,
                color = labelColor,
            )
        },
        extra = if (diff != null || statusLabel != null) {
            {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (diff != null) ToolDiffBadge(diff)
                    if (statusLabel != null) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                status.isActive -> MaterialTheme.styleColors.colorScheme.primary
                                status.isErrorLike -> MaterialTheme.textColors.danger
                                else -> MaterialTheme.textColors.tertiary
                            },
                        )
                    }
                }
            }
        } else {
            null
        },
        expanded = expanded,
        onExpandedChange = { expanded = it },
        contentVisible = expanded,
        releaseWhenClosed = true,
        timeline = timeline,
        topSpacing = topSpacing,
        content = {
            FoldToolDetail(part, status, diff, images, hazeState)
        },
    )
}

@Composable
private fun toolStatusBadgeText(status: ToolCallStatus, arguments: String): String? = when (status) {
    ToolCallStatus.STREAMING_ARGS -> {
        val bytes = arguments.toByteArray().size
        if (bytes > 0) {
            stringResource(R.string.chat_tool_status_streaming_args_bytes, formatToolArgBytes(bytes))
        } else {
            stringResource(R.string.chat_tool_status_streaming_args)
        }
    }
    ToolCallStatus.AWAITING_APPROVAL -> stringResource(R.string.chat_tool_status_awaiting_approval)
    ToolCallStatus.RUNNING -> stringResource(R.string.chat_tool_status_running)
    ToolCallStatus.BACKGROUNDED -> stringResource(R.string.chat_tool_status_backgrounded)
    ToolCallStatus.SUCCEEDED -> null
    ToolCallStatus.FAILED -> stringResource(R.string.chat_tool_status_failed)
    ToolCallStatus.TIMED_OUT -> stringResource(R.string.chat_tool_status_timed_out)
    ToolCallStatus.CANCELLED -> stringResource(R.string.chat_tool_status_cancelled)
    ToolCallStatus.DENIED -> stringResource(R.string.chat_tool_status_denied)
    ToolCallStatus.INTERRUPTED -> stringResource(R.string.chat_tool_status_interrupted)
}

private class LoadedToolDiff(val value: ToolDiff?)

// 工具行内详情：diff 预览置顶 + 中断/后台提示 + 请求参数（流式实时可见）+ 响应内容 + 回显图
@Composable
private fun FoldToolDetail(
    part: ChatMessagePart.Tool,
    status: ToolCallStatus,
    diff: ToolDiff?,
    images: List<ChatMessagePart.Image>,
    hazeState: HazeState?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        if (diff != null) {
            ToolSection(title = stringResource(R.string.chat_tool_diff_title)) {
                ToolDiffBlock(diff, hazeState = hazeState)
            }
        }
        if (status == ToolCallStatus.INTERRUPTED && part.content.isBlank()) {
            Text(
                text = stringResource(R.string.chat_tool_interrupted_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.tertiary,
            )
        }
        if (status == ToolCallStatus.BACKGROUNDED && !part.jobId.isNullOrBlank()) {
            Text(
                text = stringResource(R.string.chat_tool_background_job_hint, part.jobId.orEmpty()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.styleColors.colorScheme.primary,
            )
        }
        when (mediaTaskCardKind(part)) {
            MediaTaskCardKind.VIDEO -> VideoTaskCard(part.content)
            MediaTaskCardKind.COMFY_IMAGE -> ComfyImageTaskCard(part.content, showImage = images.isEmpty())
            null -> Unit
        }
        if (part.arguments.isNotBlank()) {
            ToolJsonSection(
                title = stringResource(R.string.chat_tool_request),
                body = part.arguments,
                hazeState = hazeState,
                documentKey = "${part.toolCallId ?: part.name}/request",
                sourceFinished = status != ToolCallStatus.STREAMING_ARGS,
            )
        }
        if (part.content.isNotBlank()) {
            ToolJsonSection(
                title = stringResource(R.string.chat_tool_response),
                body = part.content,
                hazeState = hazeState,
                documentKey = "${part.toolCallId ?: part.name}/response",
                sourceFinished = !status.isActive,
            )
        }
        images.forEach { image -> ImageAttachment(image.url) }
    }
}

internal enum class MediaTaskCardKind { VIDEO, COMFY_IMAGE }

internal fun mediaTaskCardKind(part: ChatMessagePart.Tool): MediaTaskCardKind? {
    if (part.running) return null
    return when (part.name) {
        "generate_video", "get_video_task" -> MediaTaskCardKind.VIDEO
        "generate_image_advanced", "get_image_task" -> MediaTaskCardKind.COMFY_IMAGE
        else -> null
    }
}

// 钩子行：与工具行同构——图标 + 标题 + 状态/耗时摘要 + 点开查看触发时机与产出结果
@Composable
private fun FoldHookRow(
    part: ChatMessagePart.Hook,
    timeline: StepTimelineLinks,
    topSpacing: Dp,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val failedOrBlocked = part.status.equals("failed", ignoreCase = true) ||
        part.status.equals("blocked", ignoreCase = true)
    val statusText = when {
        part.running -> stringResource(R.string.chat_hook_status_running)
        part.status.equals("blocked", ignoreCase = true) -> stringResource(R.string.chat_hook_status_blocked)
        part.status.equals("failed", ignoreCase = true) -> stringResource(R.string.chat_hook_status_failed)
        part.isInterruptedHook() -> stringResource(R.string.chat_tool_status_interrupted)
        else -> formatHookDuration(part.durationMs) ?: stringResource(R.string.chat_hook_status_completed)
    }
    val tint = when {
        part.running -> MaterialTheme.styleColors.colorScheme.primary
        failedOrBlocked -> MaterialTheme.textColors.danger
        else -> MaterialTheme.styleColors.colorScheme.onSurfaceVariant
    }
    ThinkingStepRow(
        icon = {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Tools),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(ChatPartsDimens.stepIconSize),
            )
        },
        label = {
            Text(
                text = part.title.ifBlank { part.hookId },
                style = MaterialTheme.typography.titleSmall,
                color = if (part.running) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.textColors.secondary,
            )
        },
        extra = {
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = if (failedOrBlocked) {
                    MaterialTheme.textColors.danger
                } else {
                    MaterialTheme.textColors.tertiary
                },
            )
        },
        expanded = expanded,
        onExpandedChange = { expanded = it },
        contentVisible = expanded,
        releaseWhenClosed = true,
        timeline = timeline,
        topSpacing = topSpacing,
        content = {
            FoldHookDetail(part)
        },
    )
}

@Composable
private fun FoldHookDetail(part: ChatMessagePart.Hook) {
    val stageLabel = when (part.stage) {
        "turn/before", "BEFORE_REPLY", "BEFORE_TURN" -> stringResource(R.string.chat_hook_stage_before)
        "turn/stopping", "TURN_STOPPING" -> stringResource(R.string.chat_hook_stage_stopping)
        "turn/after", "AFTER_TURN" -> stringResource(R.string.chat_hook_stage_after)
        else -> part.stage
    }
    val duration = formatHookDuration(part.durationMs)
    val meta = buildString {
        append(stageLabel)
        if (part.hookId.isNotBlank()) append(" · ").append(part.hookId)
        if (duration != null) append(" · ").append(duration)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        ToolSection(title = stringResource(R.string.chat_hook_stage_title)) {
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
        if (part.detail.isNotBlank()) {
            ToolSection(title = stringResource(R.string.chat_hook_result_title)) {
                Text(
                    text = part.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.primary,
                )
            }
        }
    }
}

private fun formatHookDuration(durationMs: Long?): String? {
    if (durationMs == null || durationMs < 0L) return null
    return if (durationMs < 1_000L) "${durationMs}ms" else String.format("%.1fs", durationMs / 1000f)
}

// 思考耗时初值（createdAt 无效回 0）
private fun initialFoldSeconds(part: ChatMessagePart.Thinking): Float {
    if (part.createdAt <= 0L) return 0f
    val end = part.finishedAt ?: System.currentTimeMillis()
    return ((end - part.createdAt) / 1000f).coerceAtLeast(0f)
}

@Preview(showBackground = true)
@Composable
private fun FoldStepItemPreview() {
    val steps = listOf(
        ChainStep.Hook(ChatMessagePart.Hook("plugin.review", "turn/before", "并行需求分析", "注入 1 段上下文：需求风险清单", "completed", 128L, false)),
        ChainStep.Tool(ChatMessagePart.Tool("read_file", "结果……", arguments = "{\"p\":\"a\"}"), emptyList()),
        ChainStep.Tool(ChatMessagePart.Tool("web_search", "结果……", arguments = "{\"q\":1}"), emptyList()),
        ChainStep.Think(ChatMessagePart.Thinking("先拆解一下……", createdAt = 1L, finishedAt = 2L)),
    )
    MioTheme {
        Column(Modifier.padding(12.dp)) {
            steps.forEachIndexed { index, step ->
                FoldStepItem(step, timeline = steps.timelineLinksAt(index), topSpacing = if (index > 0) 2.dp else 0.dp)
            }
        }
    }
}
