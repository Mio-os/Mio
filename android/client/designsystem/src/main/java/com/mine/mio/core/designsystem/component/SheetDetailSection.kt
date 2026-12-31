package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 详情页分区唯一 A 类门面（派发至 StylePack.compositeRenderer.DetailSection）。
@Composable
fun SheetDetailSection(
    title: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    LocalMioStyleKit.current.compositeRenderer.DetailSection(
        title = title,
        actionLabel = actionLabel,
        onAction = onAction,
        content = content,
    )
}
