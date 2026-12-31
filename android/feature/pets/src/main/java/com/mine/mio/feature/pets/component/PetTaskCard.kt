package com.mine.mio.feature.pets.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.pets.PetTask
import com.mine.mio.feature.pets.PetTaskTrace
import com.mine.mio.feature.pets.PetTaskTraceReader
import com.mine.mio.feature.pets.PetsUiState
import com.mine.mio.feature.pets.labelFor
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun PetTaskPanel(
    state: PetsUiState,
    traces: PetTaskTraceReader,
    close: () -> Unit,
) {
    val sessionId = state.taskSessionId
    var selected by remember(sessionId) { mutableStateOf<PetTask?>(null) }
    val task = selected
    if (task == null || sessionId == null) {
        PetTaskCard(state, close) { selected = it }
    } else key(sessionId, task.id) {
        val traceFlow = remember(sessionId, task.id) { traces.observe(sessionId, task.id) }
        val trace: PetTaskTrace? by traceFlow.collectAsStateWithLifecycle(initialValue = null)
        val latest = state.tasks.recent.firstOrNull { it.id == task.id } ?: task
        val displayed = latest.copy(state = trace?.state ?: latest.state)
        PetTaskTraceCard(
            trace,
            state.tasks.labelFor(displayed),
            displayed.state.trim().equals("running", ignoreCase = true),
            displayed.failure,
            { selected = null },
            close,
        )
    }
}

@Composable
private fun PetTaskCard(
    state: PetsUiState,
    close: () -> Unit,
    selectTask: (PetTask) -> Unit,
) {
    PetCard("桌宠任务", close) {
        val status = listOfNotNull(
            state.tasks.active?.progress?.label,
            state.tasks.queued.takeIf { it > 0 }?.let { "$it 项排队" },
        ).joinToString(" · ")
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
        if (state.tasks.recent.isEmpty()) Text("暂无", style = MaterialTheme.typography.bodySmall)
        state.tasks.recent.forEach { run ->
            PetTaskRow(run, state.tasks.labelFor(run)) { selectTask(run) }
        }
    }
}

@Composable
private fun PetTaskRow(run: PetTask, label: String, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = select).padding(vertical = MaterialTheme.mioSpacing.s),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = MaterialTheme.mioSpacing.s)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            (run.reply?.text ?: run.failure)?.let { summary ->
                Text(summary.take(ReplyPreviewCharacters), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
            }
        }
        Icon(
            LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
            contentDescription = null,
            Modifier.size(MaterialTheme.mioIcons.lg),
        )
    }
}

private const val ReplyPreviewCharacters = 140

@Preview
@Composable
private fun PetTaskCardPreview() {
    MioTheme { PetTaskCard(PetsUiState(), {}, {}) }
}
