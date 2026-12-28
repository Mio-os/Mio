package com.mine.mio.feature.chat.message.parts

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.pressScale
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.GlassSurface
import com.mine.mio.core.designsystem.theme.style.LocalBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceRimStroke
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.backdropHazeFor
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import dev.chrisbanes.haze.HazeState

internal const val TurnProcessPillTagPrefix = "turn-process-pill:"
internal fun turnProcessPillTag(turnHeadMessageId: String): String = "$TurnProcessPillTagPrefix$turnHeadMessageId"

private val PillMaxWidth = 152.dp
private val PillMinHeight = 32.dp
private val PillPaddingH = 10.dp
private val PillPaddingV = 5.dp
private val PillItemGap = 4.dp
private val PillIconSize = 14.dp
private val PillBorderWidth = 0.5.dp
private val PillReducedMotionDotSize = 6.dp
private val PillLedDotSize = 5.dp
private const val PillPulseMinAlpha = 0.38f
private const val PillPulseDurationMs = 900
private const val PillActiveBorderAlpha = 0.52f

// 回合顶栏右侧紧凑「流程」入口胶囊（与左侧头像/名称同一水平行）：
// - 汇总整回合全部思考、工具、钩子与折入续跑步骤，点击拉起 M3 1.5 ProcessExecutionSheet；
// - 视觉紧凑限宽（<= 152dp）、高 32dp 与 32dp 头像齐平（不拉大顶栏与气泡 8dp 间距），保证 360dp 窄屏与 1.3x 字体下不挤压头像与名称；
// - 运行态仅图标做透明度呼吸，开启减动效时退回静态强调圆点（空闲零 RenderNode / graphicsLayer）。
@Composable
internal fun TurnProcessPill(
    timeline: AssistantProcessTimeline,
    turnHeadMessageId: String,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    onClick: (() -> Unit)? = null,
) = TurnProcessPill(
    summary = timeline.toPillSummary(),
    turnHeadMessageId = turnHeadMessageId,
    modifier = modifier,
    hazeState = hazeState,
    onClick = onClick,
)

@Composable
internal fun TurnProcessPill(
    summary: TurnProcessPillSummary,
    turnHeadMessageId: String,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    onClick: (() -> Unit)? = null,
) {
    val openSheet = LocalOpenProcessSheet.current
    val resolvedClick = onClick ?: remember(openSheet, turnHeadMessageId) {
        { openSheet?.invoke(turnHeadMessageId); Unit }
    }
    val running = summary.hasRunningStep
    val reducedMotion = LocalReducedMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val label = turnProcessPillLabel(summary)
    val icon = processPillIcon(summary)
    val actionDesc = stringResource(R.string.chat_process_trigger_desc)

    val animatePulse = running && !reducedMotion && LocalNavForeground.current
    val pulseAlphaState = if (animatePulse) {
        val transition = rememberInfiniteTransition(label = "turnProcessPillPulse")
        transition.animateFloat(
            initialValue = PillPulseMinAlpha,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = PillPulseDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "turnProcessPillPulseAlpha",
        )
    } else {
        null
    }

    val iconTint = when {
        running -> MaterialTheme.colorScheme.primary
        summary.hasFailedStep -> MaterialTheme.textColors.danger
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val labelColor = when {
        running -> MaterialTheme.colorScheme.primary
        summary.hasFailedStep -> MaterialTheme.textColors.danger
        else -> MaterialTheme.textColors.secondary
    }
    val resolvedHaze = hazeState ?: backdropHazeFor(LocalBackdrop.current)
    val engine = LocalSurfaceEngine.current
    val basePillStyle = engine.surface(SurfaceSlot.Pill, resolvedHaze)
    val accentStrokeColor = when {
        running -> MaterialTheme.colorScheme.primary.copy(alpha = PillActiveBorderAlpha)
        summary.hasFailedStep -> MaterialTheme.textColors.danger.copy(alpha = PillActiveBorderAlpha)
        else -> null
    }
    val pillStyle = if (accentStrokeColor != null && basePillStyle.rimStroke !is SurfaceRimStroke.DirectionalBevel) {
        basePillStyle.copy(
            stroke = SurfaceStroke(PillBorderWidth, accentStrokeColor),
            rimStroke = SurfaceRimStroke.Uniform(PillBorderWidth, accentStrokeColor),
        )
    } else {
        basePillStyle
    }
    Box(
        modifier = modifier
            .heightIn(min = PillMinHeight)
            .pressScale(interactionSource)
            .testTag(turnProcessPillTag(turnHeadMessageId))
            .semantics(mergeDescendants = true) {
                contentDescription = actionDesc
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = resolvedClick,
            ),
        contentAlignment = Alignment.CenterEnd,
    ) {
        GlassSurface(
            style = pillStyle,
            shape = CircleShape,
            hazeState = resolvedHaze,
            isolateBackdropLayer = false,
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = PillMaxWidth)
                    .padding(horizontal = PillPaddingH, vertical = PillPaddingV),
                horizontalArrangement = Arrangement.spacedBy(PillItemGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
            if (running && reducedMotion) {
                Box(
                    modifier = Modifier
                        .size(PillReducedMotionDotSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            } else if (LocalMioStyleKit.current.controlTheme.accentIndicatorDot) {
                Box(
                    modifier = Modifier
                        .size(PillLedDotSize)
                        .clip(CircleShape)
                        .background(if (summary.hasFailedStep) MaterialTheme.textColors.danger else MaterialTheme.colorScheme.primary),
                )
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier
                    .size(PillIconSize)
                    .then(
                        if (pulseAlphaState != null) {
                            Modifier.graphicsLayer { alpha = pulseAlphaState.value }
                        } else {
                            Modifier
                        },
                    ),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
                Icon(
                    imageVector = AppIcons.Chevron_Right,
                    contentDescription = null,
                    tint = labelColor.copy(alpha = 0.8f),
                    modifier = Modifier.size(PillIconSize),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TurnProcessPillPreview() {
    MioTheme {
        val timeline = extractAssistantProcessTimeline(
            listOf(
                ChatMessagePart.Thinking("先查配置", createdAt = 1_000L, finishedAt = 3_300L),
                ChatMessagePart.Tool("read_file", "ok"),
                ChatMessagePart.Tool("grep", "ok"),
            ),
        )
        TurnProcessPill(
            timeline = timeline,
            turnHeadMessageId = "a1",
            onClick = {},
        )
    }
}
