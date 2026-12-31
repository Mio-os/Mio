package com.mine.mio.core.domain.workspace

import com.mine.mio.core.model.SessionConfig

// 会话工作区说明文档与工作区技能只读快照（供配置弹窗展示，支持本地与远端节点统一投影）。
data class WorkspaceSourcesSnapshot(
    val instructions: List<Pair<String, Boolean>> = emptyList(),
    val skills: List<String> = emptyList(),
    val notices: List<WorkspaceInstructionNotice> = emptyList(),
)

interface WorkspaceSourcesInspector {
    suspend fun inspect(sessionId: String, config: SessionConfig): WorkspaceSourcesSnapshot?
}
