package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.SettingsPage
import org.koin.androidx.compose.koinViewModel

/**
 * 会话·本地工具页（#54 D2）：聊天配置面板「工具 → 本地工具」的**会话版**——分区/开关/换绑全套
 * 复用助手版组件（数据面 = 本会话 config 快照，参数化见各分区 KDoc），写口分流
 * （已建会话 = 快照上改；新聊天态 = 直写助手出厂值）。语义与助手版的分界：本页改**只影响本会话**。
 *
 * 2026-10-26：内容本体抽到 [SessionLocalToolsBody]（无页壳版），弹窗内「工具」页签直接复用它
 * （省去 app 层整页入口；整页路由仍在，两处渲染同一份内容）。
 */
@Composable
fun SessionLocalToolsScreen(
    onBack: () -> Unit = {},
    viewModel: SessionLocalToolsViewModel = koinViewModel(),
) {
    SettingsPage(title = stringResource(R.string.tools_local_title_session), onBack = onBack) {
        SessionLocalToolsBody(viewModel = viewModel)
    }
}
