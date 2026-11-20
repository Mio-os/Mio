package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay

@Composable
internal fun rememberCronNext(expression: String, zone: String): Long? {
    return key(expression, zone) {
        val initial = remember { cronNext(expression, zone, Instant.now()) }
        val next by produceState(initial) {
            while (true) {
                val fireAt = value ?: break
                delay((fireAt - System.currentTimeMillis()).coerceAtLeast(1))
                value = cronNext(expression, zone, Instant.now())
            }
        }
        next
    }
}

@Composable
internal fun CronNextLabel(next: Long?, zone: String, enabled: Boolean = true) {
    val label = when {
        next == null -> stringResource(R.string.automation_cron_invalid)
        !enabled -> stringResource(R.string.automation_cron_disabled)
        else -> stringResource(
            R.string.automation_cron_next,
            Instant.ofEpochMilli(next).atZone(ZoneId.of(zone)).format(AT_FORMAT),
            zone,
        )
    }
    Text(label, color = if (next == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun CronParamDialog(
    form: TriggerFormState,
    onConfirm: (TriggerFormState) -> Unit,
    onDismiss: () -> Unit,
) {
    var expression by remember { mutableStateOf(form.cronExpr) }
    val next = rememberCronNext(expression, form.cronZone)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_trigger_cron_label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                EditorTextField(
                    label = null,
                    value = expression,
                    onValueChange = { expression = it },
                    placeholder = stringResource(R.string.automation_hint_cron),
                )
                CronNextLabel(next, form.cronZone)
            }
        },
        confirmButton = {
            TextButton(enabled = next != null, onClick = {
                onConfirm(form.copy(cronExpr = expression.trim()))
                onDismiss()
            }) { Text(stringResource(R.string.automation_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.automation_cancel)) }
        },
    )
}
