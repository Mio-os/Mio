package com.mine.minechat.feature.settings.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.feature.settings.R

// 新建主题弹窗：一色/两色/三色三分段选择，确定后带 ThemeColorMode 进创建页
@Composable
internal fun ThemeCreateModeDialog(
    onSelect: (ThemeColorMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember { mutableStateOf(ThemeColorMode.One) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_theme_mode_title)) },
        text = {
            SegmentedChoiceRow(
                options = ThemeColorMode.entries,
                selected = mode,
                onSelect = { mode = it },
                label = { option ->
                    stringResource(
                        when (option) {
                            ThemeColorMode.One -> R.string.settings_theme_mode_one
                            ThemeColorMode.Two -> R.string.settings_theme_mode_two
                            ThemeColorMode.Three -> R.string.settings_theme_mode_three
                        },
                    )
                },
            )
        },
        confirmButton = {
            TextButton(onClick = { onSelect(mode) }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun ThemeCreateModeDialogPreview() {
    MineChatTheme {
        ThemeCreateModeDialog(onSelect = {}, onDismiss = {})
    }
}
