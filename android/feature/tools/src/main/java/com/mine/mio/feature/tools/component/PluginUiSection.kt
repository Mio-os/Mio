package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.tools.R
import com.mine.mio.core.designsystem.component.MioSwitch

private val TrailingChevronSize = 18.dp

// 插件独立页面分组：启用页面开关 + 打开页面入口（仅当插件启用且页面启用时可打开）。
@Composable
internal fun PluginUiSection(
    title: String,
    pluginEnabled: Boolean,
    uiEnabled: Boolean,
    onUiEnabledChange: (Boolean) -> Unit,
    onOpenUi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canOpen = pluginEnabled && uiEnabled
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.tools_plugin_section_ui)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_plugin_ui_enable)) },
            trailingContent = { MioSwitch(checked = uiEnabled, onCheckedChange = onUiEnabledChange) },
        )
        if (canOpen) {
            item(
                onClick = onOpenUi,
                headlineContent = { Text(title.ifBlank { stringResource(R.string.tools_plugin_ui_open) }) },
                trailingContent = {
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                        contentDescription = null,
                        modifier = Modifier.size(TrailingChevronSize),
                        tint = MaterialTheme.styleColors.colorScheme.outline,
                    )
                },
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun PluginUiSectionPreview() {
    MioTheme {
        PluginUiSection(
            title = "控制台",
            pluginEnabled = true,
            uiEnabled = true,
            onUiEnabledChange = {},
            onOpenUi = {},
        )
    }
}
