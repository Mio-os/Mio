package com.mine.minechat.feature.pets.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.audio.TtsPlaybackPhase
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.pets.PetReply
import com.mine.minechat.feature.pets.PetTask
import com.mine.minechat.feature.pets.PetTaskTrace
import com.mine.minechat.feature.pets.PetTaskTraceReader
import com.mine.minechat.feature.pets.PetsUiState
import com.mine.minechat.feature.pets.labelFor

@Composable
internal fun PetTaskPanel(
    state: PetsUiState,
    traces: PetTaskTraceReader,
    close: () -> Unit,
    openSession: (String) -> Unit,
    listen: (PetReply) -> Unit,
    stopSpeaking: () -> Unit,
) {
    val sessionId = state.taskSessionId
    var selected by remember(sessionId) { mutableStateOf<PetTask?>(null) }
    val task = selected
    if (task == null || sessionId == null) {
        PetTaskCard(state, close, { sessionId?.let(openSession) }, { selected = it }, listen, stopSpeaking)
    } else key(sessionId, task.id) {
        val traceFlow = remember(sessionId, task.id) { traces.observe(sessionId, task.id) }
        val trace: PetTaskTrace? by traceFlow.collectAsStateWithLifecycle(initialValue = null)
        val latest = state.tasks.recent.firstOrNull { it.id == task.id } ?: task
        val displayed = latest.copy(state = trace?.state ?: latest.state)
        PetTaskTraceCard(trace, state.tasks.labelFor(displayed), displayed.state == "running", displayed.failure,
            { selected = null }, close, { openSession(sessionId) })
    }
}

@Composable
private fun PetTaskCard(
    state: PetsUiState,
    close: () -> Unit,
    openSession: () -> Unit,
    selectTask: (PetTask) -> Unit,
    listen: (PetReply) -> Unit,
    stopSpeaking: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PetCard("桌宠任务", close, modifier) {
        val playing = state.playback.phase != TtsPlaybackPhase.Idle
        val status = listOfNotNull(
            state.tasks.active?.progress?.label,
            state.tasks.queued.takeIf { it > 0 }?.let { "$it 项排队" },
        ).joinToString(" · ").ifEmpty { if (playing) "播报中" else "" }
        if (status.isNotEmpty() || playing) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                verticalAlignment = Alignment.CenterVertically) {
                Text(status, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                if (playing) TextButton(onClick = stopSpeaking) { Text("停止朗读") }
            }
        }
        if (state.tasks.recent.isEmpty()) Text("暂无", style = MaterialTheme.typography.bodySmall)
        state.tasks.recent.forEach { run ->
            PetTaskRow(run, state.tasks.labelFor(run), !state.voice.isBusy && !playing, { selectTask(run) }, listen)
        }
        state.playback.error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (state.taskSession != null) TextButton(onClick = openSession) { Text("查看会话") }
    }
}

@Composable
private fun PetTaskRow(run: PetTask, label: String, canListen: Boolean, select: () -> Unit, listen: (PetReply) -> Unit) {
    EntityCard(
        title = label,
        subtitle = run.reply?.text?.take(ReplyPreviewCharacters) ?: run.failure,
        onClick = select,
        trailing = run.reply?.let { reply ->
            {
                TextButton(onClick = { listen(reply) }, enabled = canListen) {
                    Text("朗读", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
    )
}

private const val ReplyPreviewCharacters = 140

@Preview
@Composable
private fun PetTaskCardPreview() {
    MineChatTheme { PetTaskCard(PetsUiState(), {}, {}, {}, {}, {}) }
}
