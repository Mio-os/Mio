package com.mine.mio.feature.automation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import java.time.LocalDateTime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.WheelSheet
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioTextButton
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 详情页触发参数弹层：按档分发（一次性 = 形态 + 时刻/延迟；每周 = 时刻 + 星期；每 N 轮 = 滚轮）。
// 确认即写（整组触发器重算落库），取消不动。
@Composable
internal fun TriggerParamDialogHost(
    kind: TriggerKind?,
    form: TriggerFormState,
    onConfirm: (TriggerFormState) -> Unit,
    onDismiss: () -> Unit,
) {
    when (kind) {
        null -> Unit
        TriggerKind.ONCE -> OnceParamDialog(form, onConfirm, onDismiss)
        TriggerKind.EVERY -> FieldParamDialog(
            title = stringResource(R.string.automation_trigger_every_label),
            initial = form.everyMinutes,
            placeholder = stringResource(R.string.automation_hint_minutes),
            onConfirm = { onConfirm(form.copy(everyMinutes = it)) },
            onDismiss = onDismiss,
        )
        TriggerKind.DAILY -> AutomationTimeDialog(
            initial = parsePickerTime(form.dailyTime),
            onConfirm = { onConfirm(form.copy(dailyTime = it.format(TIME_FORMAT))) },
            onDismiss = onDismiss,
        )
        TriggerKind.WEEKLY -> WeeklyParamDialog(form, onConfirm, onDismiss)
        TriggerKind.CRON -> CronParamDialog(form, onConfirm, onDismiss)
        TriggerKind.ROUNDS -> RoundsParamDialog(form, onConfirm, onDismiss)
    }
}

// 间隔参数确认后才回传。
@Composable
private fun FieldParamDialog(
    title: String,
    initial: String,
    placeholder: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    TextInputDialog(
        title = title,
        value = draft,
        onValueChange = { draft = it },
        confirmLabel = stringResource(R.string.automation_confirm),
        confirmEnabled = draft.toLongOrNull()?.let { it in 1..(Long.MAX_VALUE / 60_000) } == true,
        placeholder = placeholder,
        onConfirm = {
            onConfirm(draft.trim())
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

// 一次性：指定时刻 / 延迟两形态 + 值
@Composable
private fun OnceParamDialog(
    form: TriggerFormState,
    onConfirm: (TriggerFormState) -> Unit,
    onDismiss: () -> Unit,
) {
    var byClock by remember(form) { mutableStateOf(form.onceByClock) }
    var delay by remember(form) { mutableStateOf(form.onceAfterMinutes) }
    var dateTime by remember(form) {
        mutableStateOf(
            runCatching { LocalDateTime.parse(form.onceAtText, AT_FORMAT) }
                .getOrElse { LocalDateTime.now().plusHours(1).withSecond(0).withNano(0) },
        )
    }
    val atLabel = stringResource(R.string.automation_trigger_once_at)
    val afterLabel = stringResource(R.string.automation_trigger_once_after)
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_trigger_once)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m)) {
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
                    MioChip(
                        selected = byClock,
                        onClick = { byClock = true },
                        label = { Text(atLabel) },
                    )
                    MioChip(
                        selected = !byClock,
                        onClick = { byClock = false },
                        label = { Text(afterLabel) },
                    )
                }
                if (byClock) {
                    AutomationDateTimeFields(dateTime, onChange = { dateTime = it })
                } else {
                    EditorTextField(
                        label = null,
                        value = delay,
                        onValueChange = { delay = it },
                        placeholder = stringResource(R.string.automation_hint_minutes),
                    )
                }
            }
        },
        confirmButton = {
            MioTextButton(
                enabled = if (byClock) dateTime > LocalDateTime.now()
                else delay.toLongOrNull()?.let { it in 1..(Long.MAX_VALUE / 60_000) } == true,
                onClick = {
                    onConfirm(
                        if (byClock) form.copy(onceByClock = true, onceAtText = dateTime.format(AT_FORMAT))
                        else form.copy(onceByClock = false, onceAfterMinutes = delay.trim()),
                    )
                    onDismiss()
                },
            ) { Text(stringResource(R.string.automation_confirm)) }
        },
        dismissButton = {
            MioTextButton(onClick = onDismiss) { Text(stringResource(R.string.automation_cancel)) }
        },
    )
}

// 每周：时刻 + 星期多选
@Composable
private fun WeeklyParamDialog(
    form: TriggerFormState,
    onConfirm: (TriggerFormState) -> Unit,
    onDismiss: () -> Unit,
) {
    var time by remember(form) { mutableStateOf(parsePickerTime(form.weeklyTime)) }
    var days by remember(form) { mutableStateOf(form.weeklyWeekdays) }
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_trigger_repeat)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m)) {
                AutomationTimeField(time, onChange = { time = it })
                MioTextButton(onClick = { days = EveryWeekday }) {
                    Text(stringResource(R.string.automation_trigger_daily))
                }
                Row(
                    modifier = androidx.compose.ui.Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                ) {
                    EveryWeekday.forEach { day ->
                        MioChip(
                            selected = day in days,
                            onClick = { days = if (day in days) days - day else days + day },
                            label = { Text(weekdayLabel(day)) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            MioTextButton(
                enabled = days.isNotEmpty(),
                onClick = {
                    onConfirm(form.copy(weeklyTime = time.format(TIME_FORMAT), weeklyWeekdays = days))
                    onDismiss()
                },
            ) { Text(stringResource(R.string.automation_confirm)) }
        },
        dismissButton = {
            MioTextButton(onClick = onDismiss) { Text(stringResource(R.string.automation_cancel)) }
        },
    )
}

// 每 N 轮：滚轮 1..30
@Composable
private fun RoundsParamDialog(
    form: TriggerFormState,
    onConfirm: (TriggerFormState) -> Unit,
    onDismiss: () -> Unit,
) {
    val entries = (1..RoundsMax).map { stringResource(R.string.automation_rounds_option, it) }
    val current = form.roundsEvery.trim().toIntOrNull() ?: DefaultRounds
    WheelSheet(
        title = stringResource(R.string.automation_trigger_rounds_param),
        entries = entries,
        initialIndex = (current - 1).coerceIn(0, entries.lastIndex),
        onConfirm = { index ->
            onConfirm(form.copy(roundsEvery = (index + 1).toString()))
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

// 轮数上限（滚轮档位）与缺省轮数
private const val RoundsMax = 30
private const val DefaultRounds = 6
