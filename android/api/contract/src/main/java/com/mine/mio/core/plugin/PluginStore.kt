package com.mine.mio.core.plugin

import com.mine.mio.core.model.deleteTreeNoFollow
import java.io.File
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// 插件管理抽象面：本地由 PluginManager 实现，远端节点由 core:remote RemotePluginStore 实现，
// 供 feature:tools 插件列表、详情配置与独立 UI 沙箱页零感切换本机/远端插件。
interface PluginStore {
    val plugins: StateFlow<List<InstalledPlugin>>
    val brokenPlugins: StateFlow<List<BrokenPlugin>>

    suspend fun configValues(pluginId: String): Map<String, String>
    suspend fun setConfigValue(pluginId: String, key: String, value: String)
    suspend fun stageFromZip(zipBytes: ByteArray): StagedPlugin
    suspend fun scanDevPlugins(): List<DevPlugin>
    suspend fun installFrom(
        stagingDir: File,
        existingToolNames: Set<String>,
        removeSource: Boolean = false,
        confirmHighRisk: Boolean = false,
    ): PluginManifest
    fun cancelStaged(staged: StagedPlugin) {
        if (!staged.keepSource) deleteTreeNoFollow(staged.stagingDir)
    }
    suspend fun setEnabled(id: String, enabled: Boolean)
    suspend fun setUiEnabled(id: String, enabled: Boolean)
    suspend fun uninstall(id: String)
    fun resolveUiAsset(pluginId: String, relativePath: String): File?
    suspend fun invokeUiAction(pluginId: String, fn: String, args: JsonObject): JsonElement
}
