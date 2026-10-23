package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.feature.settings.R
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 偏好设置首页（分层入口）：只放五个入口（外观 / 聊天 / 布局 / 通用 / 调试），
 * 融合进同一个大气泡（首条顶圆角、中间内圆角、末条底圆角），各自点进去再展开子项。
 * 分区语义 = 按作用对象切：外观作用于全局视觉，聊天作用于消息与会话，布局作用于页面形态
 * （2026-10-24 新增，位置 = 聊天下方、通用上方），通用作用于应用行为，
 * 调试收调试向开关（2026-10-18 偏好重排：原渲染/交互/展示/功能四路并成聊天/通用/调试三路）。
 */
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
                icon = AppIcons.Settings_Ui,
                title = R.string.settings_group_visual,
                supporting = R.string.settings_group_visual_desc,
                onClick = onVisualClick,
            )
            preferenceItem(
                icon = AppIcons.Settings_Render,
                title = R.string.settings_group_chat,
                supporting = R.string.settings_group_chat_desc,
                onClick = onChatClick,
            )
            preferenceItem(
                icon = AppIcons.Layout,
                title = R.string.settings_group_layout,
                supporting = R.string.settings_group_layout_desc,
                onClick = onLayoutClick,
            )
            preferenceItem(
                icon = AppIcons.Settings_Feature,
                title = R.string.settings_group_general,
                supporting = R.string.settings_group_general_desc,
                onClick = onGeneralClick,
            )
            preferenceItem(
                icon = AppIcons.Settings_Interaction,
                title = R.string.settings_group_debug,
                supporting = R.string.settings_group_debug_desc,
                onClick = onDebugClick,
            )
        }
    }
}

/** 单个入口 item：图标 + 标题 + 一行解释（无右箭头，2026-09-19 用户拍板去掉），放进同一 CardGroup 实现融合。 */
private fun CardGroupScope.preferenceItem(
    icon: ImageVector,
    title: Int,
    supporting: Int,
    onClick: () -> Unit,
) {
    item(
        onClick = onClick,
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconMedium),
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(supporting)) },
    )
}

@Preview(showBackground = true)
@Composable
private fun SettingsPreferencesScreenPreview() {
    MineChatTheme {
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
