package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.BindingBubble
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.R

// 执行模式由用户显式选择，流程图在绑定页管理。
@Composable
internal fun RunModeDetailBody(config: SessionConfig?, onSelectMode: (RunMode) -> Unit) {
    var showPicker by remember { mutableStateOf(false) }
    val mode = config?.runMode ?: RunMode.DEFAULT
    Column(modifier = Modifier.fillMaxWidth()) {
        BindingBubble(
            title = stringResource(R.string.chat_config_runmode),
            noneText = stringResource(R.string.chat_flow_unbound),
            boundName = stringResource(
                if (mode == RunMode.FLOW) R.string.chat_runmode_flow else R.string.chat_runmode_free,
            ),
            onClick = { showPicker = true },
        )
        Text(
            text = stringResource(R.string.chat_runmode_m0_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (showPicker) {
        RunModePickerDialog(
            current = mode,
            onSelect = { onSelectMode(it); showPicker = false },
            onDismiss = { showPicker = false },
        )
    }
}

@Composable
private fun RunModePickerDialog(current: RunMode, onSelect: (RunMode) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_config_runmode)) },
        text = {
            Column {
                PickerRow(
                    label = stringResource(R.string.chat_runmode_free),
                    selected = current == RunMode.FREE,
                    onClick = { onSelect(RunMode.FREE) },
                )
                HorizontalDivider()
                PickerRow(
                    label = stringResource(R.string.chat_runmode_flow),
                    selected = current == RunMode.FLOW,
                    onClick = { onSelect(RunMode.FLOW) },
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_flow_cancel)) } },
    )
}

@Composable
private fun PickerRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = Dimens.spacingM),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) MaterialTheme.textColors.link else MaterialTheme.textColors.primary,
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun RunModeDetailBodyPreview() {
    MineChatTheme {
        RunModeDetailBody(
            config = SessionConfig(runMode = RunMode.FLOW, flowId = "f1"),
            onSelectMode = {},
        )
    }
}
