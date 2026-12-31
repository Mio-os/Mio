package com.mine.mio.feature.automation

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.MioDatePickerDialog
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.MioTimePickerDialog
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

internal fun parsePickerTime(text: String): LocalTime =
    runCatching { LocalTime.parse(text, TIME_PARSE) }.getOrElse { LocalTime.of(9, 0) }

@Composable
internal fun AutomationDateTimeFields(value: LocalDateTime, onChange: (LocalDateTime) -> Unit) {
    var pickingDate by remember { mutableStateOf(false) }
    Row {
        MioTextButton(onClick = { pickingDate = true }) { Text(stringResource(R.string.automation_select_date) + " " + value.toLocalDate()) }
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
    MioDatePickerDialog(
        state = state,
        onDismissRequest = onDismiss,
        onConfirm = { millis ->
            onConfirm(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC).toLocalDate())
        },
        confirmText = stringResource(R.string.automation_confirm),
        dismissText = stringResource(R.string.automation_cancel),
    )
}

@Composable
internal fun AutomationTimeField(value: LocalTime, onChange: (LocalTime) -> Unit) {
    var pickingTime by remember { mutableStateOf(false) }
    MioTextButton(onClick = { pickingTime = true }) { Text(value.format(TIME_FORMAT)) }
    if (pickingTime) AutomationTimeDialog(value, onChange) { pickingTime = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AutomationTimeDialog(initial: LocalTime, onConfirm: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    MioTimePickerDialog(
        state = state,
        onDismissRequest = onDismiss,
        onConfirm = { hour, minute -> onConfirm(LocalTime.of(hour, minute)) },
        title = stringResource(R.string.automation_select_time),
        confirmText = stringResource(R.string.automation_confirm),
        dismissText = stringResource(R.string.automation_cancel),
    )
}
