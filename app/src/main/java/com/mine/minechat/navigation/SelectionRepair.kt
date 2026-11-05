package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.model.log.MineLog
import org.koin.compose.koinInject

// 选中态自愈：持久化的选中助手 id 悬空/为空时重指到第一个助手并落盘，只做一次，不影响正常选中
@Composable
internal fun SelectionRepairEffect() {
    val selection: ChatSelection = koinInject()
    val assistantRepo: AssistantRepository = koinInject()
    val assistants by assistantRepo.assistants.collectAsStateWithLifecycle(
        initialValue = assistantRepo.assistantsSnapshot(),
    )
    LaunchedEffect(assistants) {
        if (assistants.isEmpty()) return@LaunchedEffect
        val id = selection.currentAssistantId.value
        if (assistants.none { it.id == id }) {
            val target = assistants.first().id
            MineLog.w("SelectionRepair", "选中助手 id='$id' 不在库（${assistants.size} 个）⇒ 重指 '$target'")
            selection.selectAssistant(target)
        }
    }
}
