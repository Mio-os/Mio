package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.TextInputDialog
import com.mine.minechat.core.designsystem.component.WheelSheet
import com.mine.minechat.core.designsystem.theme.Dimens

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
        TriggerKind.DAILY -> FieldParamDialog(
            title = stringResource(R.string.automation_trigger_daily),
            initial = form.dailyTime,
            placeholder = stringResource(R.string.automation_hint_time),
            onConfirm = { onConfirm(form.copy(dailyTime = it)) },
            onDismiss = onDismiss,
        )
        TriggerKind.WEEKLY -> WeeklyParamDialog(form, onConfirm, onDismiss)
        TriggerKind.CRON -> FieldParamDialog(
            title = stringResource(R.string.automation_trigger_cron_label),
            initial = form.cronExpr,
            placeholder = stringResource(R.string.automation_hint_cron),
            onConfirm = { onConfirm(form.copy(cronExpr = it)) },
            onDismiss = onDismiss,
        )
        TriggerKind.ROUNDS -> RoundsParamDialog(form, onConfirm, onDismiss)
    }
}

// 单值弹窗（间隔 / 每日 / cron 共用）：草稿本地持有，确认才回传
@Composable
private fun FieldParamDialog(
    title: String,
    initial: String,
    placeholder: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    TextInputDialog(
        title = title,
        value = draft,
        onValueChange = { draft = it },
        confirmLabel = stringResource(R.string.automation_confirm),
        confirmEnabled = draft.isNotBlank(),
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
    var byClock by remember { mutableStateOf(form.onceByClock) }
    var draft by remember { mutableStateOf(if (form.onceByClock) form.onceAtText else form.onceAfterMinutes) }
    val atLabel = stringResource(R.string.automation_trigger_once_at)
    val afterLabel = stringResource(R.string.automation_trigger_once_after)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_trigger_once)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    FilterChip(
                        selected = byClock,
                        onClick = { byClock = true; draft = form.onceAtText },
                        label = { Text(atLabel) },
                    )
                    FilterChip(
                        selected = !byClock,
                        onClick = { byClock = false; draft = form.onceAfterMinutes },
                        label = { Text(afterLabel) },
                    )
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    placeholder = {
                        Text(
                            stringResource(
                                if (byClock) R.string.automation_hint_datetime else R.string.automation_hint_minutes,
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = draft.isNotBlank(),
                onClick = {
                    onConfirm(
                        if (byClock) form.copy(onceByClock = true, onceAtText = draft.trim())
                        else form.copy(onceByClock = false, onceAfterMinutes = draft.trim()),
                    )
                    onDismiss()
                },
            ) { Text(stringResource(R.string.automation_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.automation_cancel)) }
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
    var time by remember { mutableStateOf(form.weeklyTime) }
    var days by remember { mutableStateOf(form.weeklyWeekdays) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_trigger_weekly)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                OutlinedTextField(
                    value = time,
                    onValueChange = { time = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.automation_hint_time)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                    (1..7).forEach { day ->
                        FilterChip(
                            selected = day in days,
                            onClick = { days = if (day in days) days - day else days + day },
                            label = { Text(weekdayLabel(day)) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = time.isNotBlank() && days.isNotEmpty(),
                onClick = {
                    onConfirm(form.copy(weeklyTime = time.trim(), weeklyWeekdays = days))
                    onDismiss()
                },
            ) { Text(stringResource(R.string.automation_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.automation_cancel)) }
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
