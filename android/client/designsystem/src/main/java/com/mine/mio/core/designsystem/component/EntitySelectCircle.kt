package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 列表卡左侧圆形单选槽唯一 A 类门面（派发至 StylePack.compositeRenderer.EntitySelectCircle）。
@Composable
fun EntitySelectCircle(
    selected: Boolean,
    unselectedIcon: ImageVector,
    contentDescription: String,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    enabled: Boolean = true,
) {
    LocalMioStyleKit.current.compositeRenderer.EntitySelectCircle(
        selected = selected,
        unselectedIcon = unselectedIcon,
        contentDescription = contentDescription,
        onSelect = onSelect,
        modifier = modifier,
        loading = loading,
        enabled = enabled,
    )
}

@Preview(showBackground = true)
@Composable
private fun EntitySelectCirclePreview() {
    MioTheme {
        val iconPack = LocalMioIconPack.current
        Row(
            modifier = Modifier.padding(MaterialTheme.mioSpacing.m),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
        ) {
            EntitySelectCircle(
                selected = true,
                unselectedIcon = iconPack.resolve(MioIconKey.SettingsServer),
                contentDescription = "已选中",
                onSelect = {},
            )
            EntitySelectCircle(
                selected = false,
                unselectedIcon = iconPack.resolve(MioIconKey.SettingsServer),
                contentDescription = "未选中",
                onSelect = {},
            )
            EntitySelectCircle(
                selected = false,
                unselectedIcon = iconPack.resolve(MioIconKey.HomePets),
                contentDescription = "切换中",
                loading = true,
                onSelect = {},
            )
        }
    }
}
