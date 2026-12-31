package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 单选候选项行唯一 A 类门面（派发至 StylePack.compositeRenderer.EntityOptionRow）。
@Composable
fun EntityOptionRow(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: EntityIconSpec? = null,
    subtitleMaxLines: Int = 1,
) {
    LocalMioStyleKit.current.compositeRenderer.EntityOptionRow(
        name = name,
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        subtitle = subtitle,
        icon = icon,
        subtitleMaxLines = subtitleMaxLines,
    )
}

@Preview(showBackground = true)
@Composable
private fun EntityOptionRowPreview() {
    MioTheme {
        Column(modifier = Modifier.padding(MaterialTheme.mioSpacing.l)) {
            EntityOptionRow(name = "角色扮演增强", selected = true, onClick = {})
            EntityOptionRow(name = "不绑定", selected = false, onClick = {})
        }
    }
}
