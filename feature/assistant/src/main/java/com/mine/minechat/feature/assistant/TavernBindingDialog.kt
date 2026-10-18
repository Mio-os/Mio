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

/** 绑定弹窗候选项（id + 展示名）。 */
data class TavernBindingOption(val id: String, val name: String)

// 绑定选择弹窗私有尺寸：候选列表限高（超出滚动）
private val BindingDialogListMaxHeight = 360.dp

/**
 * Tavern 绑定选择居中弹窗（2026-09-18 用户拍板：底部弹层改居中 AlertDialog）：
 * 候选行 = 公共 [EntityOptionRow]（首字头像 + 名称 + 行尾单选圆圈，2026-10-18
 * 拍板以圆圈选中标记替代对勾），点行暂选（圆圈随选移动、不提交），右下「确定」
 * 提交绑定、左下「取消」/点外部丢弃暂选。暂选初值 = 当前已绑项；候选为空显示
 * 占位提示且「确定」禁用。只列全局库候选；解绑走绑定页气泡行长按
 * （ConfirmDeleteDialog，见 AssistantTavernBindingScreen），弹窗内不再有「清除绑定」行。
 */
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
