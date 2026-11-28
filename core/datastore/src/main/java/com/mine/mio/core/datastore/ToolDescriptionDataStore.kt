package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// 本地工具描述覆盖的 DataStore 读写（工具名 → 覆盖描述，JSON 落盘），供 ToolDescriptionRepositoryImpl 调用
class ToolDescriptionDataStore(private val store: DataStore<Preferences>) {

    private val keyOverrides = stringPreferencesKey("overrides")
    private val json = Json { ignoreUnknownKeys = true }

    val overrides: Flow<Map<String, String>> = store.data.map { prefs ->
        prefs[keyOverrides]
            ?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
            ?: emptyMap()
    }

    suspend fun setOverride(toolName: String, description: String) {
        store.edit { prefs ->
            val current = prefs[keyOverrides]
                ?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
                ?: emptyMap()
            prefs[keyOverrides] = json.encodeToString(current + (toolName to description))
        }
    }
}
