package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntitySelectCircle
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 服务器节点列表卡：直调公共 EntityCard(selected) + EntitySelectCircle（左点选 / 中进编辑 / 右三点动作）。
@Composable
internal fun ServerNodeCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    switching: Boolean,
    selectDescription: String,
    onSelect: () -> Unit,
    onClick: () -> Unit,
    onMore: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    EntityCard(
        title = title,
        subtitle = subtitle,
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        leading = {
            EntitySelectCircle(
                selected = selected,
                unselectedIcon = LocalMioIconPack.current.resolve(MioIconKey.SettingsServer),
                contentDescription = selectDescription,
                onSelect = onSelect,
                loading = switching,
            )
        },
        onMore = onMore,
    )
}

@Preview(showBackground = true)
@Composable
private fun ServerNodeCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            ServerNodeCard(
                title = "本机",
                subtitle = "当前使用中",
                selected = true,
                switching = false,
                selectDescription = "切换到本机",
                onSelect = {},
                onClick = {},
            )
            ServerNodeCard(
                title = "云端 Linux",
                subtitle = "http://1.117.60.57:8765 · Linux",
                selected = false,
                switching = false,
                selectDescription = "切换到云端 Linux",
                onSelect = {},
                onClick = {},
                onMore = {},
            )
        }
    }
}
