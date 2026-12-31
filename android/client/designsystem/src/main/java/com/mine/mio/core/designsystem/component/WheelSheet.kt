package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 「密码锁式」滚轮底部弹层唯一 A 类门面（派发至 StylePack.compositeRenderer.WheelSheet）。
@Composable
fun WheelSheet(
    title: String,
    entries: List<String>,
    initialIndex: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    LocalMioStyleKit.current.compositeRenderer.WheelSheet(
        title = title,
        entries = entries,
        initialIndex = initialIndex,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
