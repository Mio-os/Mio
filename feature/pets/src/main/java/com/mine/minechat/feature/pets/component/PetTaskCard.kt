package com.mine.minechat.feature.pets.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.audio.TtsPlaybackPhase
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.session.AgentLiveView
import com.mine.minechat.feature.pets.PetReply
import com.mine.minechat.feature.pets.PetTask
import com.mine.minechat.feature.pets.PetTasksSnapshot
import com.mine.minechat.feature.pets.PetsUiState

@Composable
internal fun PetTaskCard(
    state: PetsUiState,
    close: () -> Unit,
    openSession: () -> Unit,
    listen: (PetReply) -> Unit,
    stopSpeaking: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PetCard("桌宠任务", close, modifier) {
        val playing = state.playback.phase != TtsPlaybackPhase.Idle
        val status = petRunStatus(state.tasks) ?: if (playing) "播报中" else null
        if (status != null || playing) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                verticalAlignment = Alignment.CenterVertically) {
                Text(status.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                if (playing) TextButton(onClick = stopSpeaking) { Text("停止朗读") }
            }
        }
        if (state.tasks.recent.isEmpty()) Text("暂无", style = MaterialTheme.typography.bodySmall)
        state.tasks.recent.forEach { run ->
            PetTaskRow(run, !state.voice.isBusy && !playing, openSession, listen)
        }
        state.playback.error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (state.taskSession != null) TextButton(onClick = openSession) { Text("查看会话") }
    }
}

@Composable
private fun PetTaskRow(run: PetTask, canListen: Boolean, openSession: () -> Unit, listen: (PetReply) -> Unit) {
    EntityCard(
        title = petStateLabel(run.state),
        subtitle = run.reply?.text?.take(ReplyPreviewCharacters) ?: run.failure,
        onClick = openSession,
        trailing = run.reply?.let { reply ->
            {
                TextButton(onClick = { listen(reply) }, enabled = canListen) {
                    Text("朗读", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
    )
}

internal fun petRunStatus(snapshot: PetTasksSnapshot): String? {
    val stage = when (snapshot.live) {
        AgentLiveView.Phase.ASSEMBLING, AgentLiveView.Phase.AWAITING_FIRST -> "正在准备"
        AgentLiveView.Phase.STREAMING -> "正在回复"
        AgentLiveView.Phase.TOOL_EXECUTING, AgentLiveView.Phase.AWAITING_ROUND -> "正在执行"
        else -> "执行中".takeIf { snapshot.recent.any { task -> task.state == "running" } }
    }
    val queued = snapshot.queued.takeIf { it > 0 }?.let { "$it 项排队" }
    return listOfNotNull(stage, queued).joinToString(" · ").ifEmpty { null }
}

internal fun petStateLabel(state: String): String = when (state) {
    "queued" -> "排队中"
    "running" -> "执行中"
    "completed" -> "已完成"
    "failed" -> "失败"
    "cancelled" -> "已取消"
    "interrupted" -> "已中断"
    "skipped" -> "已跳过"
    else -> state
}

private const val ReplyPreviewCharacters = 140

@Preview
@Composable
private fun PetTaskCardPreview() {
    MineChatTheme { PetTaskCard(PetsUiState(), {}, {}, {}, {}) }
}
