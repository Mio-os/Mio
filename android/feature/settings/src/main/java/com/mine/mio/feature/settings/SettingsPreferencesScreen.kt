package com.mine.mio.feature.settings

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.settings.R
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme

// 偏好设置首页：外观 / 聊天 / 布局 / 通用 / 调试 五个入口，融合进同一个 CardGroup
@Composable
fun SettingsPreferencesScreen(
    onBack: () -> Unit = {},
    onVisualClick: () -> Unit = {},
    onChatClick: () -> Unit = {},
    onLayoutClick: () -> Unit = {},
    onGeneralClick: () -> Unit = {},
    onDebugClick: () -> Unit = {},
) {
    SettingsPreferencesScreenContent(
        onBack = onBack,
        onVisualClick = onVisualClick,
        onChatClick = onChatClick,
        onLayoutClick = onLayoutClick,
        onGeneralClick = onGeneralClick,
        onDebugClick = onDebugClick,
    )
}

@Composable
private fun SettingsPreferencesScreenContent(
    onBack: () -> Unit,
    onVisualClick: () -> Unit,
    onChatClick: () -> Unit,
    onLayoutClick: () -> Unit,
    onGeneralClick: () -> Unit,
    onDebugClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_preferences),
        onBack = onBack,
    ) {
        CardGroup {
            preferenceItem(
                icon = MioIconKey.AppearanceUi,
                title = R.string.settings_group_visual,
                supporting = R.string.settings_group_visual_desc,
                onClick = onVisualClick,
            )
            preferenceItem(
                icon = MioIconKey.SettingsRender,
                title = R.string.settings_group_chat,
                supporting = R.string.settings_group_chat_desc,
                onClick = onChatClick,
            )
            preferenceItem(
                icon = MioIconKey.Layout,
                title = R.string.settings_group_layout,
                supporting = R.string.settings_group_layout_desc,
                onClick = onLayoutClick,
            )
            preferenceItem(
                icon = MioIconKey.SettingsFeature,
                title = R.string.settings_group_general,
                supporting = R.string.settings_group_general_desc,
                onClick = onGeneralClick,
            )
            preferenceItem(
                icon = MioIconKey.SettingsDeveloper,
                title = R.string.settings_group_debug,
                supporting = R.string.settings_group_debug_desc,
                onClick = onDebugClick,
            )
        }
    }
}

// 单个入口 item：图标 + 标题 + 一行解释
private fun CardGroupScope.preferenceItem(
    icon: MioIconKey,
    title: Int,
    supporting: Int,
    onClick: () -> Unit,
) {
    item(
        onClick = onClick,
        leadingContent = {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(icon),
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconMedium),
                tint = MaterialTheme.styleColors.colorScheme.primary,
            )
        },
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(supporting)) },
    )
}

@Preview(showBackground = true)
@Composable
private fun SettingsPreferencesScreenPreview() {
    MioTheme {
        SettingsPreferencesScreenContent(
            onBack = {},
            onVisualClick = {},
            onChatClick = {},
            onLayoutClick = {},
            onGeneralClick = {},
            onDebugClick = {},
        )
    }
}
