package com.mine.minechat.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.feature.settings.component.LayoutHomePageGroup
import org.koin.androidx.compose.koinViewModel

// 偏好·布局子页：「主页面」分区——顶栏布局两档（简洁 = 悬浮圆按钮 / 普通 = 标题顶栏）
@Composable
fun PreferenceLayoutScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceLayoutScreenContent(
        chatHeaderStyle = uiState.chatHeaderStyle,
        onBack = onBack,
        onChatHeaderStyleSelect = viewModel::onChatHeaderStyleSelect,
    )
}

@Composable
private fun PreferenceLayoutScreenContent(
    chatHeaderStyle: ChatHeaderStyle,
    onBack: () -> Unit,
    onChatHeaderStyleSelect: (ChatHeaderStyle) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_layout),
        onBack = onBack,
    ) {
        LayoutHomePageGroup(
            chatHeaderStyle = chatHeaderStyle,
            onChatHeaderStyleSelect = onChatHeaderStyleSelect,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceLayoutScreenPreview() {
    MineChatTheme {
        PreferenceLayoutScreenContent(
            chatHeaderStyle = ChatHeaderStyle.Simple,
            onBack = {},
            onChatHeaderStyleSelect = {},
        )
    }
}
