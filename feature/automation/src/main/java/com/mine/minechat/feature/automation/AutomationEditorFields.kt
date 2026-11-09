package com.mine.minechat.feature.automation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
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
import com.mine.minechat.core.designsystem.theme.Dimens

// 编辑器表单控件：触发器类型选择行 + 按类型参数区（文本框 / 星期 chips / 事件 chips）。
// 纯 UI，状态由 EditorForm 持有（AutomationTaskEditor.kt）。

// 类型标签（组合态解析；事件条件标签/WIRED_EVENTS 共用 AutomationTriggerForm.kt 的共享件）
@Composable
private fun TriggerType.label(): String = stringResource(
    when (this) {
        TriggerType.AT -> R.string.automation_trigger_at
        TriggerType.AFTER -> R.string.automation_trigger_after
        TriggerType.EVERY -> R.string.automation_trigger_every
        TriggerType.DAILY -> R.string.automation_trigger_daily
        TriggerType.WEEKLY -> R.string.automation_trigger_weekly
        TriggerType.CRON -> R.string.automation_trigger_cron
        TriggerType.EVENT -> R.string.automation_trigger_event
    },
)

// 类型选择行 + 单选弹层
@Composable
internal fun TriggerPicker(type: TriggerType, onSelect: (TriggerType) -> Unit) {
    var showPicker by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(stringResource(R.string.automation_trigger_label)) },
        supportingContent = { Text(type.label()) },
        modifier = Modifier.clickable { showPicker = true },
    )
    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text(stringResource(R.string.automation_trigger_label)) },
            text = {
                Column {
                    TriggerType.entries.forEach { candidate ->
                        ListItem(
                            headlineContent = { Text(candidate.label()) },
                            modifier = Modifier.clickable {
                                onSelect(candidate)
                                showPicker = false
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.automation_cancel)) }
            },
        )
    }
}

// 按类型的参数区：AT/AFTER/EVERY/DAILY/WEEKLY/CRON 用 param1 文本框；WEEKLY 加星期 chips；EVENT 用事件 chips。
@Composable
internal fun TriggerParamFields(
    type: TriggerType,
    param1: String,
    onParam1: (String) -> Unit,
    weekdays: Set<Int>,
    onWeekdays: (Set<Int>) -> Unit,
    events: Set<String>,
    onEvents: (Set<String>) -> Unit,
) {
    val label = stringResource(
        when (type) {
            TriggerType.AT -> R.string.automation_trigger_at
            TriggerType.AFTER -> R.string.automation_trigger_after
            TriggerType.EVERY -> R.string.automation_trigger_every
            TriggerType.DAILY -> R.string.automation_trigger_daily
            TriggerType.WEEKLY -> R.string.automation_trigger_weekly
            TriggerType.CRON -> R.string.automation_trigger_cron
            TriggerType.EVENT -> R.string.automation_trigger_event
        },
    )
    if (type != TriggerType.EVENT) {
        OutlinedTextField(
            value = param1,
            onValueChange = onParam1,
            label = { Text(label) },
            placeholder = { Text(paramPlaceholder(type)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (type == TriggerType.WEEKLY) {
        WeekdayChips(weekdays, onWeekdays)
    }
    if (type == TriggerType.EVENT) {
        EventChips(events, onEvents)
    }
}

@Composable
private fun paramPlaceholder(type: TriggerType): String = stringResource(
    when (type) {
        TriggerType.AT -> R.string.automation_hint_datetime
        TriggerType.AFTER -> R.string.automation_hint_minutes
        TriggerType.EVERY -> R.string.automation_hint_minutes
        TriggerType.DAILY -> R.string.automation_hint_time
        TriggerType.WEEKLY -> R.string.automation_hint_time
        TriggerType.CRON -> R.string.automation_hint_cron
        TriggerType.EVENT -> R.string.automation_trigger_event
    },
)

@Composable
private fun WeekdayChips(selected: Set<Int>, onToggle: (Set<Int>) -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        (1..7).forEach { day ->
            FilterChip(
                selected = day in selected,
                onClick = { onToggle(if (day in selected) selected - day else selected + day) },
                label = { Text("周$day") },
            )
        }
    }
}

@Composable
private fun EventChips(selected: Set<String>, onToggle: (Set<String>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        WIRED_EVENTS.forEach { event ->
            FilterChip(
                selected = event in selected,
                onClick = { onToggle(if (event in selected) selected - event else selected + event) },
                label = { Text(eventLabel(event)) },
            )
        }
    }
}
