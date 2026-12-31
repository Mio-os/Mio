package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

/**
 * 全仓统一语义文本徽标门面（支持紧凑角标、药丸徽标及多行横幅/带操作按钮提示条）：
 * 视觉容器与配色 100% 派发至 `LocalMioStyleKit.current.compositeRenderer.Badge`。
 */
@Composable
fun MioBadge(
    text: String,
    modifier: Modifier = Modifier,
    pill: Boolean = false,
    banner: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    LocalMioStyleKit.current.compositeRenderer.Badge(
        text = text,
        modifier = modifier,
        pill = pill,
        banner = banner,
        actionLabel = actionLabel,
        onAction = onAction,
    )
}
