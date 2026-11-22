package com.mine.mio.core.domain.session

interface SessionLifecycleCommands {
    suspend fun deleteSessions(ids: List<String>)
}
