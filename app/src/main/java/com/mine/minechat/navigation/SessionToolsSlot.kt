package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.SessionLocalToolsBody
import com.mine.minechat.feature.tools.SessionLocalToolsViewModel
import com.mine.minechat.feature.tools.SessionMcpToolsBody
import com.mine.minechat.feature.tools.SessionMcpToolsViewModel
import org.koin.androidx.compose.koinViewModel

/**
 * 会话级工具内容 slot（配置弹窗「工具」详情页两页签：0 = 本地工具 / 1 = MCP）。
 *
 * **VM 必须在弹窗外创建**（2026-10-26 事故）：配置弹窗是 `ModalBottomSheet` = **独立窗口**，
 * 在弹窗内部 `koinViewModel()` 拿到的 `ViewModelStoreOwner` 不是稳定的本页 owner
 * ⇒ VM 反复重建、`WhileSubscribed` 流永远停在初始 `null`，页面表现为「一个工具都没有」。
 * 本件在导航页层（`ChatRoute` / `SubagentChatRoute`）创建并缓存两个 VM，再把「内容 lambda」下传，
 * 与 `PromptModeSheet` / `SubagentSheet`（同样是在 ComposerBar 层拿 VM）保持同一套路。
 */
@Composable
internal fun rememberSessionToolsSlot(): @Composable (Int, SessionConfig?) -> Unit {
    val local: SessionLocalToolsViewModel = koinViewModel()
    val mcp: SessionMcpToolsViewModel = koinViewModel()
    return remember(local, mcp) {
        { tab: Int, config: SessionConfig? ->
            if (tab == 0) {
                SessionLocalToolsBody(viewModel = local, fallbackConfig = config)
            } else {
                SessionMcpToolsBody(viewModel = mcp, fallbackConfig = config)
            }
        }
    }
}
