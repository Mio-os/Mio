package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// name 决定落地文件：<filesDir>/datastore/tool_descriptions.preferences_pb
private val Context.toolDescriptionDataStore: DataStore<Preferences> by preferencesDataStore(name = "tool_descriptions")

/**
 * 本地工具描述覆盖的 DataStore 底层读写（工具名 → 覆盖描述，JSON 落盘）。
 * 不直接暴露给 app，只经 ToolDescriptionRepositoryImpl 调用。
 */
class ToolDescriptionDataStore(private val context: Context) {

    private val keyOverrides = stringPreferencesKey("overrides")

    // 覆盖表以 JSON 字符串落盘；ignoreUnknownKeys 兜底字段增删向后兼容
    private val json = Json { ignoreUnknownKeys = true }

    val overrides: Flow<Map<String, String>> = context.toolDescriptionDataStore.data.map { prefs ->
        prefs[keyOverrides]
            ?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
            ?: emptyMap()
    }

    suspend fun setOverride(toolName: String, description: String) {
        context.toolDescriptionDataStore.edit { prefs ->
            val current = prefs[keyOverrides]
                ?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
                ?: emptyMap()
            prefs[keyOverrides] = json.encodeToString(current + (toolName to description))
        }
    }
}