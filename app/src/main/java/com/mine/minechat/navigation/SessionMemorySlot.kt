package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.feature.memory.MemoryFileEditSheetPage
import com.mine.minechat.feature.memory.MemoryFileEditViewModel
import com.mine.minechat.feature.memory.ScopedMemoryViewModel
import com.mine.minechat.feature.memory.SessionMemorySheetPage
import org.koin.androidx.compose.koinViewModel

/**
 * 会话记忆页 slot（配置弹窗「记忆」块 → 页内左滑进记忆页）：记忆内容住 `feature:memory`、
 * 弹窗住 `feature:chat`，架构禁止 feature 互依赖 ⇒ 由 **app 薄壳注入**。
 *
 * VM 在**弹窗外**（导航页层）创建：弹窗是独立窗口，窗口内取 VM 不可靠（2026-10-26 工具页空页事故）。
 */
@Composable
internal fun rememberSessionMemorySlot():
    @Composable (onBack: () -> Unit, onOpenFile: (String, String, MemoryCategory) -> Unit) -> Unit {
    val viewModel: ScopedMemoryViewModel = koinViewModel()
    return remember(viewModel) {
        { onBack, onOpenFile ->
            SessionMemorySheetPage(
                onBack = onBack,
                onOpenFile = onOpenFile,
                viewModel = viewModel,
            )
        }
    }
}

/**
 * 记忆文件编辑页 slot（2026-10-27 用户令：禁止路由——记忆页点文件**继续向左**留在弹窗内编辑）。
 * VM 同样在弹窗外（导航页层）创建。
 */
@Composable
internal fun rememberSessionMemoryEditSlot():
    @Composable (name: String, category: MemoryCategory, sessionId: String, onBack: () -> Unit) -> Unit {
    val viewModel: MemoryFileEditViewModel = koinViewModel()
    return remember(viewModel) {
        { name, category, sessionId, onBack ->
            MemoryFileEditSheetPage(
                name = name,
                category = category,
                sessionId = sessionId,
                viewModel = viewModel,
                onBack = onBack,
            )
        }
    }
}
