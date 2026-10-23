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

/**
 * 偏好·布局子页（2026-10-24 新增，位置 = 偏好首页「聊天」下方、「通用」上方）：
 * 分区「主页面」——顶栏布局两档（简洁 / 普通）。下拉胶囊的拖拽/震动/吸附行为见
 * `component/SlideSelectChip`，两档文案见 `component/ChatHeaderStyleChip`。
 *
 * 简洁 = 顶栏去掉标题与副标题，左右各一个带底盘的圆按钮（底盘与输入框同配方：描边 +
 * 跟随「外观·动效·毛玻璃效果」起毛），整条**悬浮**不占布局高度、消息从其下穿过；
 * 普通 = 现行 `CenterAlignedTopAppBar`（左菜单 / 中标题 + 副标题 / 右新建），无底盘无毛玻璃。
 */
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
