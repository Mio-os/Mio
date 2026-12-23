package com.mine.mio.feature.automation

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import com.mine.mio.core.designsystem.component.MioAlertDialog

internal fun parsePickerTime(text: String): LocalTime =
    runCatching { LocalTime.parse(text, TIME_PARSE) }.getOrElse { LocalTime.of(9, 0) }

@Composable
internal fun AutomationDateTimeFields(value: LocalDateTime, onChange: (LocalDateTime) -> Unit) {
    var pickingDate by remember { mutableStateOf(false) }
    Row {
        TextButton(onClick = { pickingDate = true }) { Text(stringResource(R.string.automation_select_date) + " " + value.toLocalDate()) }
        AutomationTimeField(value.toLocalTime()) { onChange(value.with(it)) }
    }
    if (pickingDate) {
        AutomationDateDialog(
            initial = value.toLocalDate(),
            onConfirm = { onChange(LocalDateTime.of(it, value.toLocalTime())) },
            onDismiss = { pickingDate = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutomationDateDialog(initial: LocalDate, onConfirm: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            val selection = state.selectedDateMillis
            TextButton(enabled = selection != null, onClick = {
                selection?.let { onConfirm(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text(stringResource(R.string.automation_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.automation_cancel)) }
        },
    ) { DatePicker(state = state) }
}

@Composable
internal fun AutomationTimeField(value: LocalTime, onChange: (LocalTime) -> Unit) {
    var pickingTime by remember { mutableStateOf(false) }
    TextButton(onClick = { pickingTime = true }) { Text(value.format(TIME_FORMAT)) }
    if (pickingTime) AutomationTimeDialog(value, onChange) { pickingTime = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AutomationTimeDialog(initial: LocalTime, onConfirm: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_select_time)) },
        text = { TimePicker(state) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(LocalTime.of(state.hour, state.minute))
                onDismiss()
            }) { Text(stringResource(R.string.automation_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.automation_cancel)) }
        },
    )
}
