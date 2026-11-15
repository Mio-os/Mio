package com.mine.minechat.core.domain.workspace

fun interface WorkspaceRebinder {
    suspend fun bind(sessionId: String, workspaceId: String, projectContext: Boolean)
}
