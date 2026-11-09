package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import org.koin.androidx.compose.koinViewModel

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

// 任务编辑器页（独立路由 AutomationTaskEditorRoute；taskId null = 新建）：
// 加载态先出页面骨架（不留空白），Ready 后按任务快照初始化表单。
// 用户任务 = GLOBAL 锚 · ISOLATED 轨（save 内钉死）。
@Composable
fun AutomationTaskEditorScreen(
    taskId: String?,
    onBack: () -> Unit = {},
    onSaved: () -> Unit = {},
    viewModel: AutomationEditorViewModel = koinViewModel(),
) {
    LaunchedEffect(taskId) { viewModel.load(taskId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (val s = state) {
        AutomationEditorState.Loading -> SettingsPage(title = "", onBack = onBack) {}
        is AutomationEditorState.Ready -> EditorForm(s.task, onBack, onSaved, viewModel)
    }
}

@Composable
private fun EditorForm(
    existing: AutomationTask?,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: AutomationEditorViewModel,
) {
    // 快照到达后按任务 id 重算初值（首帧 Loading 已挡掉空表单）
    val formKey = existing?.id ?: "new"
    var title by rememberSaveable(formKey) { mutableStateOf(existing?.title ?: "") }
    var prompt by rememberSaveable(formKey) { mutableStateOf(existing?.prompt ?: "") }
    var type by rememberSaveable(formKey) {
        mutableStateOf(existing?.let { triggerTypeOf(it.trigger) } ?: TriggerType.AFTER)
    }
    var param1 by rememberSaveable(formKey) { mutableStateOf(existing?.let { initParam1(it.trigger) } ?: "") }
    var weekdays by remember(formKey) {
        mutableStateOf(existing?.let { (it.trigger as? AutomationTrigger.Weekly)?.weekdays } ?: emptySet())
    }
    var events by remember(formKey) {
        mutableStateOf(existing?.let { (it.trigger as? AutomationTrigger.Event)?.events } ?: emptySet())
    }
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
                        else -> viewModel.save(existing?.id, title.trim(), prompt.trim(), trigger, onSaved)
                    }
                },
            ) { Text(stringResource(R.string.automation_save)) }
        },
    ) {
        // SettingsPage 内容槽自带整页滚动——此处不得再套 verticalScroll（嵌套 = 无穷高度崩溃）
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            modifier = Modifier.padding(bottom = Dimens.spacingL),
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
                Text(
                    text = stringResource(it),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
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
