package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.textColors

// 图标右上角裸数字角标唯一 A 类门面（派发至 StylePack.compositeRenderer.CornerCountBadge）。
@Composable
fun BoxScope.CornerCountBadge(
    count: Int,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.textColors.link,
) {
    LocalMioStyleKit.current.compositeRenderer.CornerCountBadge(
        count = count,
        modifier = modifier.align(Alignment.Center),
        color = color,
    )
}
