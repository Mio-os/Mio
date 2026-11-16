package com.mine.minechat.core.domain.workspace

interface WorkspaceRebinder {
    suspend fun bind(sessionId: String, workspaceId: String, projectContext: Boolean)
    suspend fun changeDirectory(sessionId: String, workspaceId: String, path: String): Boolean
}
