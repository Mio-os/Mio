package com.mine.mio.feature.automation

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioTextButton

@Composable
internal fun TriggerSections(
    state: TriggerFormState,
    onChange: (TriggerFormState, TriggerKind) -> Unit,
    taskEnabled: Boolean = true,
) {
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TriggerKind?>(null) }
    val available = TriggerKind.entries.filterNot { it == TriggerKind.DAILY || state.isEnabled(it) }
    TriggerCard(
        form = state,
        onAdd = if (available.isEmpty()) null else { { adding = true } },
        onRemove = { onChange(state.toggle(it), it) },
        onParam = { editing = it },
        taskEnabled = taskEnabled,
    )
    if (adding) {
        TriggerTypeDialog(
            available = available,
            onPick = { editing = it; adding = false },
            onDismiss = { adding = false },
        )
    }
    val kind = editing
    if (kind != null) {
        val initial = remember(kind, state) {
            if (state.isEnabled(kind)) state
            else if (kind == TriggerKind.WEEKLY) state.toggle(kind).copy(weeklyWeekdays = EveryWeekday)
            else state.toggle(kind)
        }
        TriggerParamDialogHost(kind, initial, { onChange(it, kind) }) { editing = null }
    }
}

@Composable
private fun TriggerTypeDialog(
    available: List<TriggerKind>,
    onPick: (TriggerKind) -> Unit,
    onDismiss: () -> Unit,
) {
    val timed = available.filterNot { it == TriggerKind.ROUNDS }
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_trigger_add)) },
        text = {
            Column {
                if (timed.isNotEmpty()) {
                    Text(stringResource(R.string.automation_trigger_group_time))
                    timed.forEach { kind ->
                        MioTextButton(onClick = { onPick(kind) }) { Text(kindLabel(kind)) }
                    }
                }
                if (TriggerKind.ROUNDS in available) {
                    Text(stringResource(R.string.automation_trigger_group_rounds))
                    MioTextButton(onClick = { onPick(TriggerKind.ROUNDS) }) {
                        Text(kindLabel(TriggerKind.ROUNDS))
                    }
                }
            }
        },
        confirmButton = {
            MioTextButton(onClick = onDismiss) { Text(stringResource(R.string.automation_cancel)) }
        },
    )
}
