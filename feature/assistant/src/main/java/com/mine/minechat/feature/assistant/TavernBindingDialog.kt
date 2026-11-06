package com.mine.minechat.feature.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors

// 绑定弹窗候选项（id + 展示名）。
data class TavernBindingOption(val id: String, val name: String)

// 绑定选择弹窗私有尺寸：候选列表限高（超出滚动）
private val BindingDialogListMaxHeight = 360.dp

// 绑定选择弹窗：点行暂选（圆圈随选移动），「确定」提交绑定、「取消」丢弃暂选。
@Composable
internal fun TavernBindingDialog(
    title: String,
    options: List<TavernBindingOption>,
    selectedId: String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var tentative by remember { mutableStateOf(selectedId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (options.isEmpty()) {
                Text(
                    text = stringResource(R.string.assistant_binding_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.secondary,
                )
            } else {
                Column(
                    modifier = Modifier
                        .heightIn(max = BindingDialogListMaxHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    options.forEach { option ->
                        EntityOptionRow(
                            name = option.name,
                            selected = option.id == tentative,
                            onClick = { tentative = option.id },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { tentative?.let(onConfirm) }, enabled = tentative != null) {
                Text(stringResource(R.string.assistant_binding_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.assistant_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun TavernBindingDialogPreview() {
    MineChatTheme {
        TavernBindingDialog(
            title = "预设",
            options = listOf(
                TavernBindingOption("p1", "角色扮演增强"),
                TavernBindingOption("p2", "翻译预设"),
            ),
            selectedId = "p1",
            onConfirm = {},
            onDismiss = {},
        )
    }
}
