package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 新建与详情共用的触发条件列表。
@Composable
internal fun TriggerCard(
    form: TriggerFormState,
    onAdd: (() -> Unit)?,
    onRemove: (TriggerKind) -> Unit,
    onParam: (TriggerKind) -> Unit,
    taskEnabled: Boolean = true,
) {
    CardGroup(
        title = { Text(stringResource(R.string.automation_trigger_label)) },
        titleAction = {
            if (onAdd != null) {
                TextButton(onClick = onAdd) { Text(stringResource(R.string.automation_trigger_new)) }
            }
        },
    ) {
        TriggerKind.entries.filter(form::isEnabled).forEach { kind ->
            item(
                onClick = { onParam(kind) },
                headlineContent = { Text(kindLabel(kind)) },
                trailingContent = {
                    TextButton(onClick = { onRemove(kind) }) {
                        Text(stringResource(R.string.automation_trigger_remove))
                    }
                },
                supportingContent = {
                    Column {
                        Text(form.paramSummary(kind))
                        if (kind == TriggerKind.CRON) {
                            CronNextLabel(rememberCronNext(form.cronExpr, form.cronZone), form.cronZone, taskEnabled)
                        }
                    }
                },
            )
        }
    }
}

// 档名（开关行标题）
@Composable
internal fun kindLabel(kind: TriggerKind): String = stringResource(
    when (kind) {
        TriggerKind.ONCE -> R.string.automation_trigger_once
        TriggerKind.EVERY -> R.string.automation_trigger_every_label
        TriggerKind.DAILY -> R.string.automation_trigger_daily
        TriggerKind.WEEKLY -> R.string.automation_trigger_repeat
        TriggerKind.CRON -> R.string.automation_trigger_cron_label
        TriggerKind.ROUNDS -> R.string.automation_trigger_rounds
    },
)

@Preview(showBackground = true)
@Composable
private fun TriggerCardPreview() {
    MineChatTheme {
        TriggerCard(
            form = TriggerFormState(roundsEnabled = true, roundsEvery = "6"),
            onAdd = {},
            onRemove = {},
            onParam = {},
        )
    }
}
