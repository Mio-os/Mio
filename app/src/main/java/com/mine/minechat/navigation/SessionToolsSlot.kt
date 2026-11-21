package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.SessionLocalToolsBody
import com.mine.minechat.feature.tools.SessionLocalToolsViewModel
import com.mine.minechat.feature.tools.SessionToolBindings
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

// 会话级工具内容 slot（配置弹窗「工具」详情页，只剩本地工具单页）；VM 必须在弹窗外创建后下传
@Composable
internal fun rememberSessionToolsSlot(owner: SessionConfigOwner): @Composable (Int, SessionConfig?) -> Unit {
    val local: SessionLocalToolsViewModel = koinViewModel(parameters = { parametersOf(owner) })
    return remember(local) {
        { _: Int, config: SessionConfig? ->
            SessionLocalToolsBody(viewModel = local, fallbackConfig = config)
        }
    }
}

@Composable
internal fun rememberSessionResourceBindingsSlot(
    owner: SessionConfigOwner,
): @Composable (SessionConfig?, CardGroupScope.() -> Unit, CardGroupScope.() -> Unit) -> Unit {
    val local: SessionLocalToolsViewModel = koinViewModel(parameters = { parametersOf(owner) })
    return remember(local) {
        { config, calls, agent ->
            SessionToolBindings(viewModel = local, fallbackConfig = config, callItems = calls, agentItems = agent)
        }
    }
}

@Composable
internal fun SessionDirectorySlot(owner: SessionConfigOwner, dismiss: () -> Unit) {
    val local: SessionLocalToolsViewModel = koinViewModel(key = "directory:${owner.sessionId}:${owner.assistantId}",
        parameters = { parametersOf(owner) })
    com.mine.minechat.feature.tools.SessionDirectoryEditor(local, dismiss)
}
