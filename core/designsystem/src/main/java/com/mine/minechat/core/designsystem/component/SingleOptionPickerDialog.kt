package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 候选列表限高（选项可能上百条，超了内滚）
private val OptionPickerMaxHeight = 420.dp

// 单选项：id 落库值、label 显示名（空 label 由调用方先兜成「未命名」）
data class OptionPickerItem(val id: String, val label: String)

// 单选弹层：点行即选即关（不叠暂选/确定两步），行样式 = EntityOptionRow；
// 解绑可由调用方在候选最前面塞一条空 id 的「不使用」项
@Composable
fun SingleOptionPickerDialog(
    title: String,
    options: List<OptionPickerItem>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    selectedIds: Set<String>? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = OptionPickerMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                options.forEach { option ->
                    EntityOptionRow(
                        name = option.label,
                        selected = selectedIds?.contains(option.id) ?: (option.id == selectedId),
                        onClick = {
                            onSelect(option.id)
                            if (selectedIds == null) onDismiss()
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(if (selectedIds == null) R.string.common_cancel else R.string.common_close))
            }
        },
    )
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun SingleOptionPickerDialogPreview() {
    MineChatTheme {
        SingleOptionPickerDialog(
            title = "选择世界书",
            options = listOf(
                OptionPickerItem(id = "", label = "不使用"),
                OptionPickerItem(id = "w1", label = "世界观"),
                OptionPickerItem(id = "w2", label = "角色设定集"),
            ),
            selectedId = "w1",
            onSelect = {},
            onDismiss = {},
        )
    }
}
