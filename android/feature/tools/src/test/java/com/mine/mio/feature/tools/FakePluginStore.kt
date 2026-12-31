package com.mine.mio.feature.tools

import com.mine.mio.core.model.deleteTreeNoFollow
import com.mine.mio.core.plugin.BrokenPlugin
import com.mine.mio.core.plugin.DevPlugin
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginManifestParser
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.plugin.StagedPlugin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * `feature:tools` 单测共用的纯契约 [PluginStore] 测试桩（无旧 JVM 插件执行器依赖）。
 */
internal class FakePluginStore(
    private val pluginsDir: File,
    private val devRootDir: File? = null,
) : PluginStore {

    override val plugins = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    override val brokenPlugins = MutableStateFlow<List<BrokenPlugin>>(emptyList())
    var lastRemoveSource: Boolean? = null
        private set
    var lastConfirmHighRisk: Boolean? = null
        private set

    private val configs = mutableMapOf<String, MutableMap<String, String>>()

    init {
        pluginsDir.mkdirs()
        reloadFromDisk()
    }

    fun reloadFromDisk() {
        val loaded = pluginsDir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }
            ?.mapNotNull { dir ->
                val manifestFile = File(dir, "manifest.json")
                if (!manifestFile.isFile) return@mapNotNull null
                val manifest = PluginManifestParser.parse(manifestFile.readText())
                val script = File(dir, "main.js").takeIf { it.isFile }?.readText().orEmpty()
                InstalledPlugin(manifest = manifest, script = script, enabled = true, dir = dir)
            }
            ?.sortedBy { it.manifest.id }
            .orEmpty()
        plugins.value = loaded
    }

    override suspend fun configValues(pluginId: String): Map<String, String> =
        configs[pluginId]?.toMap().orEmpty()

    override suspend fun setConfigValue(pluginId: String, key: String, value: String) {
        configs.getOrPut(pluginId) { mutableMapOf() }[key] = value
    }

    override suspend fun stageFromZip(zipBytes: ByteArray): StagedPlugin {
        val staging = File(pluginsDir, ".staging/${UUID.randomUUID()}").apply { mkdirs() }
        var entries = 0
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries++
                val out = File(staging, entry.name)
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.writeBytes(zis.readBytes())
                }
            }
        }
        if (entries == 0) throw PluginException("压缩包为空或格式无效")
        val manifestFile = File(staging, "manifest.json")
        if (!manifestFile.isFile) throw PluginException("压缩包缺少 manifest.json")
        val manifest = PluginManifestParser.parse(manifestFile.readText())
        return StagedPlugin(manifest = manifest, stagingDir = staging, keepSource = false)
    }

    override suspend fun scanDevPlugins(): List<DevPlugin> {
        val root = devRootDir ?: return emptyList()
        if (!root.isDirectory) return emptyList()
        val found = mutableListOf<DevPlugin>()
        root.listFiles { f -> f.isDirectory }?.forEach { envDir ->
            val filesDir = File(envDir, "files")
            filesDir.listFiles { f -> f.isDirectory }?.forEach { candidate ->
                val mf = File(candidate, "manifest.json")
                if (mf.isFile) {
                    runCatching { PluginManifestParser.parse(mf.readText()) }.getOrNull()?.let { manifest ->
                        found += DevPlugin(manifest = manifest, dir = candidate, envName = envDir.name)
                    }
                }
            }
        }
        return found
    }

    override suspend fun installFrom(
        stagingDir: File,
        existingToolNames: Set<String>,
        removeSource: Boolean,
        confirmHighRisk: Boolean,
    ): PluginManifest {
        lastRemoveSource = removeSource
        lastConfirmHighRisk = confirmHighRisk
        val mf = File(stagingDir, "manifest.json")
        if (!mf.isFile) throw PluginException("缺少 manifest.json")
        val manifest = PluginManifestParser.parse(mf.readText())
        val ownExistingTools = plugins.value
            .firstOrNull { it.manifest.id == manifest.id }
            ?.manifest?.tools?.map { it.name }?.toSet().orEmpty()
        val collision = manifest.tools.map { it.name }.firstOrNull { it in (existingToolNames - ownExistingTools) }
        if (collision != null) throw PluginException("工具名冲突：$collision")
        val dest = File(pluginsDir, manifest.id).apply { mkdirs() }
        stagingDir.listFiles()?.forEach { child ->
            if (child.isFile) child.copyTo(File(dest, child.name), overwrite = true)
        }
        val script = File(dest, "main.js").takeIf { it.isFile }?.readText().orEmpty()
        val item = InstalledPlugin(manifest = manifest, script = script, enabled = true, dir = dest)
        plugins.value = plugins.value.filterNot { it.manifest.id == manifest.id } + item
        if (removeSource) {
            deleteTreeNoFollow(stagingDir)
        }
        return manifest
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        plugins.value = plugins.value.map { if (it.manifest.id == id) it.copy(enabled = enabled) else it }
    }

    override suspend fun setUiEnabled(id: String, enabled: Boolean) {
        plugins.value = plugins.value.map { if (it.manifest.id == id) it.copy(uiEnabled = enabled) else it }
    }

    override suspend fun uninstall(id: String) {
        plugins.value = plugins.value.filterNot { it.manifest.id == id }
        configs.remove(id)
    }

    override fun resolveUiAsset(pluginId: String, relativePath: String): File? = null

    override suspend fun invokeUiAction(pluginId: String, fn: String, args: JsonObject): JsonElement =
        JsonObject(emptyMap())
}
