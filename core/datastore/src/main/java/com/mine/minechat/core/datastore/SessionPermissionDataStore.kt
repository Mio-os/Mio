package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

private val Context.permissionStore by preferencesDataStore("session_permissions")
private val plannedSessions = stringSetPreferencesKey("planned_sessions")

class SessionPermissionDataStore(context: Context) {
    private val store = context.permissionStore
    val planned = store.data.map { it[plannedSessions].orEmpty() }

    suspend fun setPlanned(sessionId: String, planned: Boolean) {
        store.edit { preferences ->
            val ids = preferences[plannedSessions].orEmpty()
            preferences[plannedSessions] = if (planned) ids + sessionId else ids - sessionId
        }
    }

    suspend fun retainSessions(sessionIds: Set<String>) {
        store.edit { it[plannedSessions] = it[plannedSessions].orEmpty().intersect(sessionIds) }
    }
}
