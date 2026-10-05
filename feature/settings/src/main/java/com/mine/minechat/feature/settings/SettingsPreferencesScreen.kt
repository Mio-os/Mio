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
 * 偏好设置首页（分层入口）：只放五个入口（视觉 / 渲染 / 交互 / 展示 / 功能），
 * 融合进同一个大气泡（首条顶圆角、中间内圆角、末条底圆角），各自点进去再展开子项。
 */
@Composable
fun SettingsPreferencesScreen(
    onBack: () -> Unit = {},
    onVisualClick: () -> Unit = {},
    onRenderClick: () -> Unit = {},
    onInteractionClick: () -> Unit = {},
    onDisplayClick: () -> Unit = {},
    onFunctionClick: () -> Unit = {},
) {
    SettingsPreferencesScreenContent(
        onBack = onBack,
        onVisualClick = onVisualClick,
        onRenderClick = onRenderClick,
        onInteractionClick = onInteractionClick,
        onDisplayClick = onDisplayClick,
        onFunctionClick = onFunctionClick,
    )
}

@Composable
private fun SettingsPreferencesScreenContent(
    onBack: () -> Unit,
    onVisualClick: () -> Unit,
    onRenderClick: () -> Unit,
    onInteractionClick: () -> Unit,
    onDisplayClick: () -> Unit,
    onFunctionClick: () -> Unit,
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
                title = R.string.settings_group_render,
                supporting = R.string.settings_group_render_desc,
                onClick = onRenderClick,
            )
            preferenceItem(
                icon = AppIcons.Settings_Interaction,
                title = R.string.settings_group_interaction,
                supporting = R.string.settings_group_interaction_desc,
                onClick = onInteractionClick,
            )
            preferenceItem(
                icon = AppIcons.Settings_Component,
                title = R.string.settings_group_display,
                supporting = R.string.settings_group_display_desc,
                onClick = onDisplayClick,
            )
            preferenceItem(
                icon = AppIcons.Settings_Feature,
                title = R.string.settings_group_function,
                supporting = R.string.settings_group_function_desc,
                onClick = onFunctionClick,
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
            onRenderClick = {},
            onInteractionClick = {},
            onDisplayClick = {},
            onFunctionClick = {},
        )
    }
}