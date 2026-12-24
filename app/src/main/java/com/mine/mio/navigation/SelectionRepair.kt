package com.mine.mio.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.model.log.MineLog
import org.koin.compose.koinInject
import org.koin.core.context.GlobalContext

// 选中态自愈：已挂载的非空助手 ID 在当前已收敛节点上被删除时安全纠偏；
// 未挂载角色卡（assistantId == ""）属于合法状态，绝不强制挂载或踢出当前会话。
@Composable
internal fun SelectionRepairEffect() {
    val selection: ChatSelection = koinInject()
    val serverNodes: ServerNodesController? = remember { GlobalContext.getOrNull()?.getOrNull() }
    val activeNodeId by selection.activeNodeId.collectAsStateWithLifecycle()
    val serverState = serverNodes?.activeState?.collectAsStateWithLifecycle()?.value
    val assistantRepo = koinInject<MioApi>().chat.assistants
    val assistants by assistantRepo.assistants.collectAsStateWithLifecycle(
        initialValue = assistantRepo.assistantsSnapshot(),
    )
    LaunchedEffect(activeNodeId, serverState?.activeNodeId, serverState?.status, assistants) {
        if (serverState != null &&
            (serverState.status == ActiveServerStatus.CONNECTING || serverState.activeNodeId != activeNodeId)
        ) {
            return@LaunchedEffect
        }
        val id = selection.currentAssistantId.value
        if (id.isBlank() || assistants.isEmpty()) return@LaunchedEffect
        if (assistants.none { it.id == id }) {
            if (selection.selectedSessionId.value != null) {
                MineLog.w("SelectionRepair", "已挂载助手 id='$id' 不在当前节点库中 ⇒ 卸载角色卡保留当前会话")
                selection.syncAssistantForSession("")
            } else {
                val target = assistants.first().id
                MineLog.w("SelectionRepair", "选中助手 id='$id' 不在库（${assistants.size} 个）⇒ 重指 '$target'")
                selection.selectAssistant(target)
            }
        }
    }
}
