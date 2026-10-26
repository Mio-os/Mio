package com.mine.minechat.feature.globalconfig.component

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

/**
 * 全局配置页内容（无状态，只收 `state` + [GlobalConfigActions]）：
 * 顶栏折叠骨架 [SettingsPage]（公共骨架，禁手搭 Scaffold）+ 一行说明 + 四段内容
 * （注入四气泡 → 参数两行 → 压缩两卡 → 引用三气泡；件全部是公共件，见 GlobalConfigSections）。
 *
 * 顶栏右上 = **恢复出厂**（`AppIcons.Refresh`）：确认后整包写回 `SessionConfig()`，与「从未配置过」逐键等价。
 */
@Composable
internal fun GlobalConfigContent(
    state: GlobalConfigUiState,
    onBack: () -> Unit,
    actions: GlobalConfigActions,
    onResetClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.global_config_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onResetClick) {
                Icon(
                    imageVector = AppIcons.Refresh,
                    contentDescription = stringResource(R.string.global_config_reset),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(Dimens.circleButtonIconMedium),
                )
            }
        },
    ) {
        Text(
            text = stringResource(R.string.global_config_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Dimens.spacingS),
        )
        GlobalBindingBubbles(state = state, actions = actions)
        GlobalParamSection(config = state.config, actions = actions)
        GlobalCompressBubbles(state = state, actions = actions)
        GlobalReferenceBubbles(state = state, actions = actions)
    }
}

@Preview(showBackground = true, heightDp = 1400)
@Composable
private fun GlobalConfigContentPreview() {
    MineChatTheme {
        GlobalConfigContent(
            state = GlobalConfigUiState(
                config = SessionConfig(
                    temperature = 0.7f,
                    topP = 1f,
                    compressTriggerPercent = 75,
                    compressKeepPercent = 30,
                    compressTargetTokens = 1200,
                ),
            ),
            onBack = {},
            actions = GlobalConfigActions(),
            onResetClick = {},
        )
    }
}
