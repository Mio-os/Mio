package com.mine.minechat.core.domain.session

interface SessionLifecycleCommands {
    suspend fun deleteSessions(ids: List<String>)
}
