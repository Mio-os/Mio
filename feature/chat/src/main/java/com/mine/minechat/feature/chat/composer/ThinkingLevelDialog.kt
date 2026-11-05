package com.mine.minechat.feature.chat.composer

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.ThinkingLevelSlider
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

// 思考档位弹窗（旧样式恢复）：AlertDialog + 公共 ThinkingLevelSlider，档名/选中位来自当前模型，
// 点档即写回模型，不关窗可连续调，点「完成」收起。模型 chip 两叉与配置菜单「思考」行共用。
@Composable
internal fun ThinkingLevelDialog(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_config_thinking_dialog_title)) },
        text = {
            ThinkingLevelSlider(
                labels = labels,
                selectedIndex = selectedIndex,
                onSelect = onSelect,
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_config_dialog_done))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun ThinkingLevelDialogPreview() {
    MineChatTheme {
        ThinkingLevelDialog(
            labels = listOf("关闭", "低", "中", "高"),
            selectedIndex = 2,
            onSelect = {},
            onDismiss = {},
        )
    }
}
