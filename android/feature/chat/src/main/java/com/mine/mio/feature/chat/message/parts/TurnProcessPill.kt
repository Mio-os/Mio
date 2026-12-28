package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.backdropHazeFor
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import dev.chrisbanes.haze.HazeState

internal const val TurnProcessPillTagPrefix = "turn-process-pill:"
internal fun turnProcessPillTag(turnHeadMessageId: String): String = "$TurnProcessPillTagPrefix$turnHeadMessageId"

/** 当前打开执行过程底抽屉对应的回合头消息 ID（用于向 `MioChatStageRenderer.TurnProcessPill` 透传 `expanded` 状态）。 */
internal val LocalActiveProcessSheetMessageId = compositionLocalOf<String?> { null }

// 回合顶栏右侧紧凑「流程」入口胶囊：纯业务状态与语义绑定层，视觉表面、形状与动效 100% 委派给当前 StylePack.chatStageRenderer.TurnProcessPill。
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
    val label = turnProcessPillLabel(summary)
    val icon = LocalMioIconPack.current.resolve(processPillIconKey(summary))
    val actionDesc = stringResource(R.string.chat_process_trigger_desc)
    val resolvedHaze = hazeState ?: backdropHazeFor(LocalBackdrop.current)
    val expanded = LocalActiveProcessSheetMessageId.current == turnHeadMessageId

    LocalMioStyleKit.current.chatStageRenderer.TurnProcessPill(
        label = label,
        running = summary.hasRunningStep,
        expanded = expanded,
        onClick = resolvedClick,
        modifier = modifier
            .testTag(turnProcessPillTag(turnHeadMessageId))
            .semantics(mergeDescendants = true) {
                contentDescription = actionDesc
            },
        failed = summary.hasFailedStep,
        hazeState = resolvedHaze,
        leadingIcon = icon,
    )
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
