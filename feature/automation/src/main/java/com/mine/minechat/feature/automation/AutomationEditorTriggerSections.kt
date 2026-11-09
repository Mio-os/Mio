package com.mine.minechat.feature.automation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import com.mine.minechat.core.designsystem.component.CardGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.theme.Dimens

// 编辑器「触发方式」区：六档多选（一次性/间隔/每日/每周/cron/每 N 轮），每档开关 + 参数。
// 纯 UI，状态由 EditorForm 持有（TriggerFormState 见 AutomationTriggerForm.kt）。

@Composable
internal fun TriggerSections(
    state: TriggerFormState,
    onChange: (TriggerFormState) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.automation_trigger_label)) }) {
        // 一次性（时刻/延迟两形态）
        item(
            onClick = { onChange(state.copy(onceEnabled = !state.onceEnabled)) },
            headlineContent = { Text(stringResource(R.string.automation_trigger_once)) },
            trailingContent = {
                Switch(checked = state.onceEnabled, onCheckedChange = { onChange(state.copy(onceEnabled = it)) })
            },
        )
        if (state.onceEnabled) {
            item(
                onClick = { onChange(state.copy(onceByClock = !state.onceByClock)) },
                headlineContent = {
                    Text(
                        stringResource(
                            if (state.onceByClock) R.string.automation_trigger_once_at
                            else R.string.automation_trigger_once_after,
                        ),
                    )
                },
            )
        }
        // 固定间隔
        item(
            onClick = { onChange(state.copy(everyEnabled = !state.everyEnabled)) },
            headlineContent = { Text(stringResource(R.string.automation_trigger_every)) },
            trailingContent = {
                Switch(checked = state.everyEnabled, onCheckedChange = { onChange(state.copy(everyEnabled = it)) })
            },
        )
        // 每日
        item(
            onClick = { onChange(state.copy(dailyEnabled = !state.dailyEnabled)) },
            headlineContent = { Text(stringResource(R.string.automation_trigger_daily)) },
            trailingContent = {
                Switch(checked = state.dailyEnabled, onCheckedChange = { onChange(state.copy(dailyEnabled = it)) })
            },
        )
        // 每周
        item(
            onClick = { onChange(state.copy(weeklyEnabled = !state.weeklyEnabled)) },
            headlineContent = { Text(stringResource(R.string.automation_trigger_weekly)) },
            trailingContent = {
                Switch(checked = state.weeklyEnabled, onCheckedChange = { onChange(state.copy(weeklyEnabled = it)) })
            },
        )
        // cron
        item(
            onClick = { onChange(state.copy(cronEnabled = !state.cronEnabled)) },
            headlineContent = { Text(stringResource(R.string.automation_trigger_cron)) },
            trailingContent = {
                Switch(checked = state.cronEnabled, onCheckedChange = { onChange(state.copy(cronEnabled = it)) })
            },
        )
        // 每 N 轮
        item(
            onClick = { onChange(state.copy(roundsEnabled = !state.roundsEnabled)) },
            headlineContent = { Text(stringResource(R.string.automation_trigger_rounds)) },
            supportingContent = { Text(stringResource(R.string.automation_trigger_rounds_desc)) },
            trailingContent = {
                Switch(checked = state.roundsEnabled, onCheckedChange = { onChange(state.copy(roundsEnabled = it)) })
            },
        )
    }
    // 启用档的参数框（CardGroup 外独立排布——SettingsPage 内容槽自带整页滚动）
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        if (state.onceEnabled && state.onceByClock) {
            TriggerParamField(
                label = stringResource(R.string.automation_trigger_once_at),
                value = state.onceAtText,
                placeholder = stringResource(R.string.automation_hint_datetime),
                onValueChange = { onChange(state.copy(onceAtText = it)) },
            )
        }
        if (state.onceEnabled && !state.onceByClock) {
            TriggerParamField(
                label = stringResource(R.string.automation_trigger_once_after),
                value = state.onceAfterMinutes,
                placeholder = stringResource(R.string.automation_hint_minutes),
                onValueChange = { onChange(state.copy(onceAfterMinutes = it)) },
            )
        }
        if (state.everyEnabled) {
            TriggerParamField(
                label = stringResource(R.string.automation_trigger_every),
                value = state.everyMinutes,
                placeholder = stringResource(R.string.automation_hint_minutes),
                onValueChange = { onChange(state.copy(everyMinutes = it)) },
            )
        }
        if (state.dailyEnabled) {
            TriggerParamField(
                label = stringResource(R.string.automation_trigger_daily),
                value = state.dailyTime,
                placeholder = stringResource(R.string.automation_hint_time),
                onValueChange = { onChange(state.copy(dailyTime = it)) },
            )
        }
        if (state.weeklyEnabled) {
            TriggerParamField(
                label = stringResource(R.string.automation_trigger_weekly),
                value = state.weeklyTime,
                placeholder = stringResource(R.string.automation_hint_time),
                onValueChange = { onChange(state.copy(weeklyTime = it)) },
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                (1..7).forEach { day ->
                    FilterChip(
                        selected = day in state.weeklyWeekdays,
                        onClick = {
                            onChange(
                                state.copy(
                                    weeklyWeekdays = if (day in state.weeklyWeekdays) state.weeklyWeekdays - day else state.weeklyWeekdays + day,
                                ),
                            )
                        },
                        label = { Text(weekdayLabel(day)) },
                    )
                }
            }
        }
        if (state.cronEnabled) {
            TriggerParamField(
                label = stringResource(R.string.automation_trigger_cron),
                value = state.cronExpr,
                placeholder = stringResource(R.string.automation_hint_cron),
                onValueChange = { onChange(state.copy(cronExpr = it)) },
            )
        }
        if (state.roundsEnabled) {
            TriggerParamField(
                label = stringResource(R.string.automation_trigger_rounds),
                value = state.roundsEvery,
                placeholder = stringResource(R.string.automation_hint_rounds),
                onValueChange = { onChange(state.copy(roundsEvery = it)) },
            )
        }
    }
}

@Composable
private fun TriggerParamField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun weekdayLabel(iso: Int): String = when (iso) {
    1 -> "一"; 2 -> "二"; 3 -> "三"; 4 -> "四"; 5 -> "五"; 6 -> "六"; else -> "日"
}
