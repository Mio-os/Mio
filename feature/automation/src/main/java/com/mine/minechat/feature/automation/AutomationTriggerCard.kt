package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 详情页「触发方式」区：编辑页那六档直接做成开关（勾上即生效，参数就地补默认值）；
// 每档开启后下方多一行参数（点开选值）——「每 N 轮」那行就是「第 N 轮」。
@Composable
internal fun TriggerCard(
    form: TriggerFormState,
    onToggle: (TriggerKind) -> Unit,
    onParam: (TriggerKind) -> Unit,
    taskEnabled: Boolean = true,
) {
    CardGroup(title = { Text(stringResource(R.string.automation_trigger_label)) }) {
        TriggerKind.entries.forEach { kind ->
            item(
                onClick = { onToggle(kind) },
                headlineContent = { Text(kindLabel(kind)) },
                trailingContent = {
                    Switch(checked = form.isEnabled(kind), onCheckedChange = { onToggle(kind) })
                },
            )
            if (form.isEnabled(kind)) {
                item(
                    onClick = { onParam(kind) },
                    headlineContent = { Text(paramLabel(kind, form)) },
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
}

// 档名（开关行标题）
@Composable
private fun kindLabel(kind: TriggerKind): String = stringResource(
    when (kind) {
        TriggerKind.ONCE -> R.string.automation_trigger_once
        TriggerKind.EVERY -> R.string.automation_trigger_every_label
        TriggerKind.DAILY -> R.string.automation_trigger_daily
        TriggerKind.WEEKLY -> R.string.automation_trigger_weekly
        TriggerKind.CRON -> R.string.automation_trigger_cron_label
        TriggerKind.ROUNDS -> R.string.automation_trigger_rounds
    },
)

// 参数行标题（点开选值）：一次性按当前形态给「指定时刻 / 延迟（分钟）」
@Composable
private fun paramLabel(kind: TriggerKind, form: TriggerFormState): String = stringResource(
    when (kind) {
        TriggerKind.ONCE ->
            if (form.onceByClock) R.string.automation_trigger_once_at else R.string.automation_trigger_once_after
        TriggerKind.EVERY -> R.string.automation_trigger_every_label
        TriggerKind.DAILY -> R.string.automation_trigger_daily
        TriggerKind.WEEKLY -> R.string.automation_trigger_weekly
        TriggerKind.CRON -> R.string.automation_trigger_cron_label
        TriggerKind.ROUNDS -> R.string.automation_trigger_rounds_param
    },
)

@Preview(showBackground = true)
@Composable
private fun TriggerCardPreview() {
    MineChatTheme {
        TriggerCard(
            form = TriggerFormState(roundsEnabled = true, roundsEvery = "6"),
            onToggle = {},
            onParam = {},
        )
    }
}
