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

/**
 * 工具级配置的 DataStore 底层读写（本地工具组自身的持久化设置，一个工具组一类 key）。
 * 不直接暴露给 app，只经 ToolSettingsRepositoryImpl 调用；后续工具组配置在本文件加 key，不新开文件。
 */
class ToolSettingsDataStore(private val context: Context) {

    private val keyHanimeCookie = stringPreferencesKey("hanime_cookie")

    // MCP「长时任务运行」白名单：装的是 serverId。
    // 为什么是一个集合而不是「每服务器一个 key」：MCP 服务器由用户随时增删、id 是运行期生成的，
    // 静态 key 无从预置。为什么不上 McpServer 模型：那是服务器的身份属性，而这是**本机偏好**
    // （换台设备该不该长跑是另一回事）；落到模型上还要多一次 Room Migration。
    private val keyMcpLongTaskServers = stringSetPreferencesKey("mcp_long_task_servers")

    // #67 工具按需暴露：两个集合语义都是「null = 未设置 = 缺省」（缺省 ≠ 空集——
    // 空集是用户显式全关）。缺省值在 Repository 层给（入池 = 全组 / 常驻 = DEFAULT_RESIDENT_TOOL_NAMES）。
    private val keyPooledLocalGroups = stringSetPreferencesKey("pooled_local_groups")
    private val keyResidentToolNames = stringSetPreferencesKey("resident_tool_names")

    val hanimeCookie: Flow<String> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyHanimeCookie] ?: ""
    }

    suspend fun setHanimeCookie(cookie: String) {
        context.toolSettingsDataStore.edit { prefs -> prefs[keyHanimeCookie] = cookie }
    }

    val mcpLongTaskServerIds: Flow<Set<String>> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyMcpLongTaskServers].orEmpty()
    }

    /** 开/关某个 MCP 服务器的「长时任务运行」（只影响 tools/call 超时上限，不影响连接）。 */
    suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
        context.toolSettingsDataStore.edit { prefs ->
            val current = prefs[keyMcpLongTaskServers].orEmpty()
            prefs[keyMcpLongTaskServers] = if (enabled) current + serverId else current - serverId
        }
    }

    /** 入池组集合（null = 未设置 = 缺省全组；空集 = 用户显式全关）。 */
    val pooledLocalGroups: Flow<Set<String>?> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyPooledLocalGroups]
    }

    suspend fun setPooledLocalGroups(groups: Set<String>) {
        context.toolSettingsDataStore.edit { prefs -> prefs[keyPooledLocalGroups] = groups }
    }

    /** 常驻工具名集合（null = 未设置 = 缺省名录；空集 = 显式全关 = 纯聊天）。 */
    val residentToolNames: Flow<Set<String>?> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyResidentToolNames]
    }

    suspend fun setResidentToolNames(names: Set<String>) {
        context.toolSettingsDataStore.edit { prefs -> prefs[keyResidentToolNames] = names }
    }
}
