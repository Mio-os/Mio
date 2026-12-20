package com.mine.mio.core.plugin

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import com.mine.mio.core.model.deleteTreeNoFollow
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

// 插件私有持久化数据（配置值 + 轻量 KV）：
// 存储在 pluginsDir/.data/<pluginId>/，与插件代码目录物理隔离——覆盖升级不丢配置与游标，卸载时一并清理。
class PluginStorage(private val dataRoot: File) {

    private val json = Json { ignoreUnknownKeys = true }
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
    private val lock = Any()

    // 读取原始已保存配置（不含默认值）。
    fun configValues(pluginId: String): Map<String, String> = synchronized(lock) {
        readMap(fileFor(pluginId, CONFIG_FILE))
    }

    // 读取解析后的完整配置（未保存键回落 manifest.settings 的 default）。
    fun resolvedConfig(manifest: PluginManifest): Map<String, String> {
        val saved = configValues(manifest.id)
        return buildMap {
            manifest.settings.forEach { spec ->
                val value = saved[spec.key]
                put(spec.key, if (value.isNullOrEmpty()) spec.default else value)
            }
            saved.forEach { (k, v) -> if (k !in this && v.isNotEmpty()) put(k, v) }
        }
    }

    // 写入单个配置项（空串即清除覆盖，回到默认值）。
    fun setConfigValue(pluginId: String, key: String, value: String) = synchronized(lock) {
        val file = fileFor(pluginId, CONFIG_FILE)
        val current = readMap(file).toMutableMap()
        if (value.isEmpty()) current.remove(key) else current[key] = value
        writeMap(file, current)
    }

    // ---- 插件私有 KV（游标、映射表、轻量缓存；单插件 512KB 上限） ----

    fun kvGet(pluginId: String, key: String): String? = synchronized(lock) {
        readMap(fileFor(pluginId, KV_FILE))[key]
    }

    fun kvSet(pluginId: String, key: String, value: String) = synchronized(lock) {
        if (key.isBlank()) throw PluginException("kv key 不能为空")
        val file = fileFor(pluginId, KV_FILE)
        val current = readMap(file).toMutableMap()
        current[key] = value
        val encoded = json.encodeToString(mapSerializer, current)
        if (encoded.toByteArray(Charsets.UTF_8).size > MAX_KV_BYTES) {
            throw PluginException("插件 $pluginId 的 KV 存储超过 ${MAX_KV_BYTES / 1024}KB 上限")
        }
        writeTextAtomically(file, encoded)
    }

    fun kvRemove(pluginId: String, key: String) = synchronized(lock) {
        val file = fileFor(pluginId, KV_FILE)
        val current = readMap(file).toMutableMap()
        if (current.remove(key) != null) writeMap(file, current)
    }

    fun kvKeys(pluginId: String): List<String> = synchronized(lock) {
        readMap(fileFor(pluginId, KV_FILE)).keys.sorted()
    }

    fun deletePluginData(pluginId: String) = synchronized(lock) {
        val dir = pluginDir(pluginId)
        val path = dir.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return@synchronized
        val attrs = runCatching {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        }.getOrNull() ?: return@synchronized
        if (attrs.isSymbolicLink || attrs.isOther) {
            Files.deleteIfExists(path)
            return@synchronized
        }
        val rootReal = runCatching { dataRoot.toPath().toRealPath() }.getOrNull() ?: return@synchronized
        val dirReal = runCatching { path.toRealPath() }.getOrNull() ?: return@synchronized
        if (dirReal.startsWith(rootReal) && dirReal != rootReal) {
            deleteTreeNoFollow(dirReal.toFile())
        }
    }

    internal fun pluginDir(pluginId: String): File {
        val safeId = validatePluginId(pluginId)
        val rootPath = dataRoot.toPath().toAbsolutePath().normalize()
        val candidate = rootPath.resolve(safeId).normalize()
        if (candidate.parent != rootPath) {
            throw PluginException("非法插件数据目录：$pluginId")
        }
        return candidate.toFile()
    }

    private fun fileFor(pluginId: String, name: String): File = File(pluginDir(pluginId), name)

    private fun readMap(file: File): Map<String, String> {
        if (!file.isFile) return emptyMap()
        return runCatching {
            val raw = file.inputStream().use {
                String(com.mine.mio.core.model.readStreamBounded(it, 8 * 1024 * 1024, "插件存储文件"), Charsets.UTF_8)
            }
            json.decodeFromString(mapSerializer, raw)
        }.getOrDefault(emptyMap())
    }

    private fun writeMap(file: File, map: Map<String, String>) {
        writeTextAtomically(file, json.encodeToString(mapSerializer, map))
    }

    private fun writeTextAtomically(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp-${java.util.UUID.randomUUID()}")
        try {
            tmp.writeText(text)
            try {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    companion object {
        private const val CONFIG_FILE = "config.json"
        private const val KV_FILE = "kv.json"
        const val MAX_KV_BYTES = 512 * 1024
    }
}
