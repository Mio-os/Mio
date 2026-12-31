package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 单选项：id 落库值、label 显示名（空 label 由调用方先兜成「未命名」）
data class OptionPickerItem(val id: String, val label: String)

// 单选/多选候选项弹窗唯一 A 类门面（派发至 StylePack.compositeRenderer.SingleOptionPickerDialog）。
@Composable
fun SingleOptionPickerDialog(
    title: String,
    options: List<OptionPickerItem>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    selectedIds: Set<String>? = null,
) {
    LocalMioStyleKit.current.compositeRenderer.SingleOptionPickerDialog(
        title = title,
        options = options,
        selectedId = selectedId,
        onSelect = onSelect,
        onDismiss = onDismiss,
        selectedIds = selectedIds,
    )
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun SingleOptionPickerDialogPreview() {
    MioTheme {
        SingleOptionPickerDialog(
            title = "选择预设",
            options = listOf(
                OptionPickerItem(id = "p1", label = "默认预设"),
                OptionPickerItem(id = "w2", label = "角色设定集"),
            ),
            selectedId = "w1",
            onSelect = {},
            onDismiss = {},
        )
    }
}
