package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 值胶囊：设置类行尾「当前值」的唯一件——委托当前 StylePack 的 controlRenderer.ValuePill 渲染。
@Composable
fun ValuePill(text: String, modifier: Modifier = Modifier) {
    LocalMioStyleKit.current.controlRenderer.ValuePill(text = text, modifier = modifier)
}

@Preview(showBackground = true)
@Composable
private fun ValuePillPreview() {
    MioTheme {
        Box(modifier = Modifier.padding(MaterialTheme.mioSpacing.l)) {
            ValuePill(text = "跟随系统")
        }
    }
}
