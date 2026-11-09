package com.mine.minechat.feature.automation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.AutomationEvent
import com.mine.minechat.core.model.AutomationTrigger

// 触发器类型（七种并列；ordinal 与选择器顺序一致）
internal enum class TriggerType { AT, AFTER, EVERY, DAILY, WEEKLY, CRON, EVENT }

internal fun triggerTypeOf(trigger: AutomationTrigger): TriggerType = when (trigger) {
    is AutomationTrigger.At -> TriggerType.AT
    is AutomationTrigger.After -> TriggerType.AFTER
    is AutomationTrigger.Every -> TriggerType.EVERY
    is AutomationTrigger.Daily -> TriggerType.DAILY
    is AutomationTrigger.Weekly -> TriggerType.WEEKLY
    is AutomationTrigger.Cron -> TriggerType.CRON
    is AutomationTrigger.Event -> TriggerType.EVENT
}

// 类型标签（组合态解析）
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

// 编辑器可接线的事件（2026-11-09 已接线的五件；job_finished 常量保留未接线不进选择器）
internal val WIRED_EVENTS = listOf(
    AutomationEvent.TURN_FINISHED,
    AutomationEvent.SESSION_LEFT,
    AutomationEvent.CONTEXT_COMPACTED,
    AutomationEvent.APP_HIDDEN,
    AutomationEvent.APP_STARTED,
)

@Composable
private fun eventLabel(event: String): String = stringResource(
    when (event) {
        AutomationEvent.TURN_FINISHED -> R.string.automation_event_turn_finished
        AutomationEvent.SESSION_LEFT -> R.string.automation_event_session_left
        AutomationEvent.CONTEXT_COMPACTED -> R.string.automation_event_context_compacted
        AutomationEvent.APP_HIDDEN -> R.string.automation_event_app_hidden
        else -> R.string.automation_event_app_started
    },
)

// 任务编辑器（2026-11-09 D3/D4 M2 口径）：标题 + 提示词 + 七种触发器；
// 用户任务 = GLOBAL 锚 · ISOLATED 轨（saveTask 内钉死）。
@Composable
internal fun AutomationTaskEditor(
    viewModel: AutomationViewModel,
    onBack: () -> Unit,
) {
    val page = viewModel.page.collectAsStateWithLifecycle().value as? AutomationPage.EditorPage ?: return
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val existing = page.taskId?.let { id -> tasks.firstOrNull { it.id == id } }

    var title by rememberSaveable { mutableStateOf(existing?.title ?: "") }
    var prompt by rememberSaveable { mutableStateOf(existing?.prompt ?: "") }
    var type by rememberSaveable { mutableStateOf(existing?.let { triggerTypeOf(it.trigger) } ?: TriggerType.AFTER) }
    var param1 by rememberSaveable { mutableStateOf(existing?.let { initParam1(it.trigger) } ?: "") }
    var weekdays by remember { mutableStateOf(existing?.let { (it.trigger as? AutomationTrigger.Weekly)?.weekdays } ?: emptySet()) }
    var events by remember { mutableStateOf(existing?.let { (it.trigger as? AutomationTrigger.Event)?.events } ?: emptySet()) }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    SettingsPage(
        title = stringResource(if (existing == null) R.string.automation_create else R.string.automation_edit),
        onBack = onBack,
        topBarActions = {
            TextButton(
                onClick = {
                    val trigger = buildTrigger(type, param1, weekdays, events)
                    when {
                        title.isBlank() || prompt.isBlank() -> errorRes = R.string.automation_field_required
                        trigger == null -> errorRes = R.string.automation_field_invalid
                        else -> viewModel.saveTask(page.taskId, title.trim(), prompt.trim(), trigger)
                    }
                },
            ) { Text(stringResource(R.string.automation_save)) }
        },
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.automation_title_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text(stringResource(R.string.automation_prompt_label)) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            TriggerPicker(type = type, onSelect = { type = it })
            TriggerParamFields(type, param1, { param1 = it }, weekdays, { weekdays = it }, events, { events = it })
            errorRes?.let {
                Text(text = stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// 类型选择行 + 单选弹层
@Composable
private fun TriggerPicker(type: TriggerType, onSelect: (TriggerType) -> Unit) {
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
private fun TriggerParamFields(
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

// ── 纯函数（单测直钉）──

// 表单 → 触发器；参数非法 = null
internal fun buildTrigger(
    type: TriggerType,
    param1: String,
    weekdays: Set<Int>,
    events: Set<String>,
): AutomationTrigger? = when (type) {
    TriggerType.AT -> parseAt(param1)
    TriggerType.AFTER -> param1.trim().toLongOrNull()?.takeIf { it > 0 }?.let(::parseAfter)
    TriggerType.EVERY -> param1.trim().toLongOrNull()?.takeIf { it > 0 }?.let(::parseEvery)
    TriggerType.DAILY -> parseDaily(param1)
    TriggerType.WEEKLY -> parseWeekly(param1, weekdays)
    TriggerType.CRON -> parseCron(param1)
    TriggerType.EVENT -> parseEvent(events)
}

// 编辑既有任务时参数框初值
internal fun initParam1(trigger: AutomationTrigger): String = when (trigger) {
    is AutomationTrigger.At ->
        java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(trigger.instant), java.time.ZoneId.systemDefault())
            .format(AT_FORMAT)
    is AutomationTrigger.After -> (trigger.delaySeconds / 60).toString()
    is AutomationTrigger.Every -> (trigger.intervalSeconds / 60).toString()
    is AutomationTrigger.Daily -> trigger.time
    is AutomationTrigger.Weekly -> trigger.time
    is AutomationTrigger.Cron -> trigger.expression
    is AutomationTrigger.Event -> ""
}
