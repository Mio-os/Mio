package com.mine.mio.feature.automation

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.theme.styleColors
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
private fun cronNextLabelText(next: Long?, zone: String, enabled: Boolean = true): String = when {
    next == null -> stringResource(R.string.automation_cron_invalid)
    !enabled -> stringResource(R.string.automation_cron_disabled)
    else -> {
        val zoneId = runCatching { ZoneId.of(zone) }.getOrElse { ZoneId.systemDefault() }
        stringResource(
            R.string.automation_cron_next,
            Instant.ofEpochMilli(next).atZone(zoneId).format(AT_FORMAT),
            zoneId.id,
        )
    }
}

@Composable
internal fun CronNextLabel(next: Long?, zone: String, enabled: Boolean = true) {
    val label = cronNextLabelText(next, zone, enabled)
    Text(label, color = if (next == null) MaterialTheme.styleColors.colorScheme.error else MaterialTheme.styleColors.colorScheme.onSurfaceVariant)
}

@Composable
internal fun CronParamDialog(
    form: TriggerFormState,
    onConfirm: (TriggerFormState) -> Unit,
    onDismiss: () -> Unit,
) {
    var expression by remember { mutableStateOf(form.cronExpr) }
    val next = rememberCronNext(expression, form.cronZone)
    TextInputDialog(
        title = stringResource(R.string.automation_trigger_cron_label),
        value = expression,
        onValueChange = { expression = it },
        placeholder = stringResource(R.string.automation_hint_cron),
        confirmLabel = stringResource(R.string.automation_confirm),
        confirmEnabled = next != null,
        isError = next == null,
        supportingText = cronNextLabelText(next, form.cronZone),
        onConfirm = {
            onConfirm(form.copy(cronExpr = expression.trim()))
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}
