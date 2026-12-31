package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

/**
 * 全仓统一内嵌药丸壳门面（供 ModelCapsule / WideCapsule 等 B 类业务模板复用）：
 * 外壳材质与圆角 100% 派发至 `LocalMioStyleKit.current.compositeRenderer.InsetCapsule`。
 */
@Composable
fun MioInsetCapsule(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    LocalMioStyleKit.current.compositeRenderer.InsetCapsule(
        modifier = modifier,
        content = content,
    )
}
