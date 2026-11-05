package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.feature.memory.MemoryFileEditSheetPage
import com.mine.minechat.feature.memory.MemoryFileEditViewModel
import com.mine.minechat.feature.memory.ScopedMemoryViewModel
import com.mine.minechat.feature.memory.SessionMemorySheetPage
import org.koin.androidx.compose.koinViewModel

// 会话记忆页 slot：feature:memory 与 feature:chat 互不依赖，由 app 壳注入；VM 在弹窗外创建（弹窗是独立窗口）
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

// 记忆文件编辑页 slot：VM 同样在弹窗外创建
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
