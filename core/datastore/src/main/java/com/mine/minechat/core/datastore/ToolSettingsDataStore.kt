package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// name 决定落地文件：<filesDir>/datastore/tool_settings.preferences_pb
private val Context.toolSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "tool_settings")

// 工具级配置的 DataStore 读写（本地工具组自身的持久化设置），供 ToolSettingsRepositoryImpl 调用；新工具组配置在本文件加 key
class ToolSettingsDataStore(private val context: Context) {

    private val keyHanimeCookie = stringPreferencesKey("hanime_cookie")

    // MCP「长时任务运行」白名单（装 serverId 集合：服务器 id 运行期生成，静态 key 无从预置）
    private val keyMcpLongTaskServers = stringSetPreferencesKey("mcp_long_task_servers")

    val hanimeCookie: Flow<String> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyHanimeCookie] ?: ""
    }

    suspend fun setHanimeCookie(cookie: String) {
        context.toolSettingsDataStore.edit { prefs -> prefs[keyHanimeCookie] = cookie }
    }

    val mcpLongTaskServerIds: Flow<Set<String>> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyMcpLongTaskServers].orEmpty()
    }

    // 开/关某 MCP 服务器的「长时任务运行」（只影响 tools/call 超时上限，不影响连接）
    suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
        context.toolSettingsDataStore.edit { prefs ->
            val current = prefs[keyMcpLongTaskServers].orEmpty()
            prefs[keyMcpLongTaskServers] = if (enabled) current + serverId else current - serverId
        }
    }

    // per-tool 禁用集（禁用 = 池外搜不到 + dispatcher 点名被拒）
    private val keyDisabledToolNames = stringSetPreferencesKey("disabled_tool_names")

    val disabledToolNames: Flow<Set<String>> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyDisabledToolNames].orEmpty()
    }

    suspend fun setToolDisabled(name: String, disabled: Boolean) {
        context.toolSettingsDataStore.edit { prefs ->
            val current = prefs[keyDisabledToolNames].orEmpty()
            prefs[keyDisabledToolNames] = if (disabled) current + name else current - name
        }
    }

    // 常驻例外表（例外件无论勾组与否恒常驻）
    private val keyResidentExtraToolNames = stringSetPreferencesKey("resident_extra_tool_names")

    val residentExtraToolNames: Flow<Set<String>> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyResidentExtraToolNames].orEmpty()
    }

    suspend fun setToolResidentExtra(name: String, resident: Boolean) {
        context.toolSettingsDataStore.edit { prefs ->
            val current = prefs[keyResidentExtraToolNames].orEmpty()
            prefs[keyResidentExtraToolNames] = if (resident) current + name else current - name
        }
    }
}
