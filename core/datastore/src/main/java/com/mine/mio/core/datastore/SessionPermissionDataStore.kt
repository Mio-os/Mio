package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.mine.mio.core.model.SessionPermissionRecords
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val plannedSessions = stringSetPreferencesKey("planned_sessions")
private val fullGrantsKey = stringPreferencesKey("full_grants")

class SessionPermissionDataStore(private val store: DataStore<Preferences>) {
    val records: Flow<SessionPermissionRecords> = store.data.map { preferences ->
        SessionPermissionRecords(
            planned = preferences[plannedSessions].orEmpty(),
            fullGrants = decodeFullGrants(preferences),
        )
    }

    suspend fun setPlanned(sessionId: String, planned: Boolean) {
        store.edit { preferences ->
            val ids = preferences[plannedSessions].orEmpty()
            preferences[plannedSessions] = if (planned) ids + sessionId else ids - sessionId
            writeFullGrants(preferences, decodeFullGrants(preferences) - sessionId)
        }
    }

    suspend fun setFull(sessionId: String, grantId: String) {
        store.edit { preferences ->
            preferences[plannedSessions] = preferences[plannedSessions].orEmpty() - sessionId
            writeFullGrants(preferences, decodeFullGrants(preferences) + (sessionId to grantId))
        }
    }

    suspend fun retainSessions(sessionIds: Set<String>) {
        store.edit { preferences ->
            preferences[plannedSessions] = preferences[plannedSessions].orEmpty().intersect(sessionIds)
            writeFullGrants(preferences, decodeFullGrants(preferences).filterKeys { it in sessionIds })
        }
    }

    private fun decodeFullGrants(preferences: Preferences): Map<String, String> =
        preferences[fullGrantsKey]
            ?.let { runCatching { Json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
            .orEmpty()

    private fun writeFullGrants(preferences: MutablePreferences, grants: Map<String, String>) {
        if (grants.isEmpty()) preferences.remove(fullGrantsKey)
        else preferences[fullGrantsKey] = Json.encodeToString(grants)
    }
}
