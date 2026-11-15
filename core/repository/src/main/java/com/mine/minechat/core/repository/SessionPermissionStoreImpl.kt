package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.SessionPermissionDataStore
import com.mine.minechat.core.domain.tool.SessionPermissionStore

internal class SessionPermissionStoreImpl(private val dataStore: SessionPermissionDataStore) : SessionPermissionStore {
    override val planned = dataStore.planned
    override suspend fun setPlanned(sessionId: String, planned: Boolean) = dataStore.setPlanned(sessionId, planned)
    override suspend fun retainSessions(sessionIds: Set<String>) = dataStore.retainSessions(sessionIds)
}
