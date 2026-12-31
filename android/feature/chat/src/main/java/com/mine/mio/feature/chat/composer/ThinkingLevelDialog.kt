package com.mine.mio.feature.chat.composer

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppDialogSurface
import com.mine.mio.core.designsystem.component.FocuslessScrimDialog
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.ThinkingLevelSlider
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.R
import com.mine.mio.core.designsystem.theme.mioBaselines

// 卡片宽（滑条内部 fillMaxWidth，需定宽）与内衬（对齐 M3 AlertDialog 默认 24dp）
private val thinkingCardWidth = 320.dp
private val thinkingCardPadding = 24.dp

// 思考档位弹窗（旧样式恢复）：居中卡 + 公共 ThinkingLevelSlider，档名/选中位来自当前模型，
// 点档即写回模型，不关窗可连续调，点「完成」收起。模型 chip 两叉与配置菜单「思考」行共用。
// 壳 = FocuslessScrimDialog（不抢窗口焦点：键盘在场不收）；无焦点弹窗自带前台受控 BackHandler 拦截返回键。
@Composable
internal fun ThinkingLevelDialog(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = LocalNavForeground.current, onBack = onDismiss)
    }
    FocuslessScrimDialog(onDismiss = onDismiss) {
        AppDialogSurface(
            modifier = Modifier
                .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset)
                .widthIn(max = thinkingCardWidth)
                .fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(thinkingCardPadding)) {
                Text(
                    text = stringResource(R.string.chat_config_thinking_dialog_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                ThinkingLevelSlider(
                    labels = labels,
                    selectedIndex = selectedIndex,
                    onSelect = onSelect,
                    modifier = Modifier.padding(vertical = thinkingCardPadding),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    MioTextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.chat_config_dialog_done))
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ThinkingLevelDialogPreview() {
    MioTheme {
        ThinkingLevelDialog(
            labels = listOf("关闭", "低", "中", "高"),
            selectedIndex = 2,
            onSelect = {},
            onDismiss = {},
        )
    }
}
