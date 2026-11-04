package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.SessionLocalToolsBody
import com.mine.minechat.feature.tools.SessionLocalToolsViewModel
import org.koin.androidx.compose.koinViewModel

/**
 * 会话级工具内容 slot（配置弹窗「工具」详情页；#67：只剩本地工具单页——MCP 页签已退役，
 * 会话不再承载 MCP 配置〔准入 = 设置 → 工具集合 → MCP 的 server 开关〕）。
 *
 * **VM 必须在弹窗外创建**：配置弹窗是 `ModalBottomSheet` = **独立窗口**，
 * 在弹窗内部 `koinViewModel()` 拿到的 `ViewModelStoreOwner` 不是稳定的本页 owner
 * ⇒ VM 反复重建、`WhileSubscribed` 流永远停在初始 `null`，页面表现为「一个工具都没有」。
 * 本件在导航页层（`ChatRoute` / `SubagentChatRoute`）创建并缓存 VM，再把「内容 lambda」下传，
 * 与 `PromptModeSheet` / `SubagentSheet`（同样是在 ComposerBar 层拿 VM）保持同一套路。
 * 签名的 `tab: Int` 保留（历史参数位——ToolsDetailPage 单页签化后不再分派，恒走本地工具）。
 */
@Composable
internal fun rememberSessionToolsSlot(): @Composable (Int, SessionConfig?) -> Unit {
    val local: SessionLocalToolsViewModel = koinViewModel()
    return remember(local) {
        { _: Int, config: SessionConfig? ->
            SessionLocalToolsBody(viewModel = local, fallbackConfig = config)
        }
    }
}
