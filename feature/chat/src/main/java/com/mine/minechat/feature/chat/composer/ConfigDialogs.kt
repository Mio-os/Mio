package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.ThinkingLevelSlider
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

/**
 * 思考档位弹窗（配置区「思考」行卡唤起）：滑条与思考子页同源（designsystem [ThinkingLevelSlider]，
 * §5 两次法则上提），拖档/点刻度即时写库生效（Room Flow 重发射 → 行卡副标题与滑条同步），
 * 弹窗不关可连续调档；「完成」= 收弹窗。#54 D1：旧「详细」跳助手思考子页的入口已整链拔除
 * ——面板所有编辑全会话化，深度编辑（模板/档位表）归助手详情入口。
 *
 * 2026-10-26：工具去向弹窗（`ToolsChooserDialog`）**已删**——「工具」块改单击直接右滑进
 * [ToolsDetailPage]，页内底部药丸页签条切「本地工具 / MCP」。
 */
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
private fun ConfigDialogsPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            ThinkingLevelDialog(
                labels = listOf("关闭", "低", "中", "高"),
                selectedIndex = 2,
                onSelect = {},
                onDismiss = {},
            )
        }
    }
}
