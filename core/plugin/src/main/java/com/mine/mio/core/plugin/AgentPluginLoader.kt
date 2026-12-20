package com.mine.mio.core.plugin

import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.deleteTreeNoFollow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File

// 统一插件目录加载器：同时兼容开放标准 Agent Plugins 1.0.0（plugin.json + 可选 skills/、mcp.json、com.mine.mio/extension.json）
// 与历史 manifest.json + main.js，确保官方 1.0.0 样例包与现有单测均可在 JVM 核直接运行。
internal object AgentPluginLoader {
    const val PLUGIN_JSON = "plugin.json"
    const val MCP_JSON = "mcp.json"
    const val MIO_NAMESPACE = "com.mine.mio"
    const val EXTENSION_JSON = "extension.json"
    internal const val MAX_MANIFEST_BYTES = 1 * 1024 * 1024
    internal const val MAX_SCRIPT_BYTES = 8 * 1024 * 1024

    private val json = Json { ignoreUnknownKeys = true }

    data class LoadedPluginDir(
        val manifest: PluginManifest,
        val script: String,
    )

    @Serializable
    private data class StandardPluginJson(
        @SerialName("\$schema") val schema: String = "",
        val name: String = "",
        val version: String? = null,
        val description: String? = null,
    )

    @Serializable
    private data class MioExtensionJson(
        val id: String? = null,
        val displayName: String? = null,
        val entry: String? = null,
        val permissions: List<String> = emptyList(),
        val settings: List<PluginSettingSpec> = emptyList(),
        val tools: List<PluginToolSpec> = emptyList(),
        val runtime: PluginRuntimeSpec? = null,
        val hooks: List<PluginHookSpec> = emptyList(),
        val commands: List<PluginCommandSpec> = emptyList(),
        val ui: PluginUiSpec? = null,
    )

    @Serializable
    private data class StandardMcpJson(
        val mcpServers: Map<String, StandardMcpEntry> = emptyMap(),
    )

    @Serializable
    private data class StandardMcpEntry(
        val transport: String? = null,
        val url: String = "",
        val command: String = "",
        val args: List<String> = emptyList(),
        val headers: Map<String, String> = emptyMap(),
    )

    fun normalizeExtractedDir(stageDir: File) {
        if (File(stageDir, PLUGIN_JSON).isFile || File(stageDir, PluginManager.MANIFEST_FILE).isFile) return
        val visible = stageDir.listFiles().orEmpty().filter { f ->
            f.name != "__MACOSX" && !f.name.startsWith(".")
        }
        if (visible.size != 1 || !visible[0].isDirectory) return
        val wrapper = visible[0]
        if (!File(wrapper, PLUGIN_JSON).isFile && !File(wrapper, PluginManager.MANIFEST_FILE).isFile) return
        wrapper.listFiles().orEmpty().forEach { item ->
            val dst = File(stageDir, item.name)
            if (!item.renameTo(dst)) {
                item.copyRecursively(dst, overwrite = true)
                deleteTreeNoFollow(item)
            }
        }
        deleteTreeNoFollow(wrapper)
    }

    fun looksLikePlugin(dir: File): Boolean =
        File(dir, PLUGIN_JSON).isFile ||
            (File(dir, PluginManager.MANIFEST_FILE).isFile && File(dir, PluginManager.SCRIPT_FILE).isFile)

    fun loadFromDir(dir: File): LoadedPluginDir {
        val pluginJsonFile = File(dir, PLUGIN_JSON)
        if (pluginJsonFile.isFile) {
            return loadAgentPluginV1(dir, pluginJsonFile)
        }
        val manifestFile = File(dir, PluginManager.MANIFEST_FILE)
        val scriptFile = File(dir, PluginManager.SCRIPT_FILE)
        if (!manifestFile.isFile) throw PluginException("缺少 plugin.json 或 manifest.json")
        if (!scriptFile.isFile) throw PluginException("缺少 main.js")
        val manifest = PluginManifestParser.parse(readBoundedText(manifestFile, MAX_MANIFEST_BYTES, PluginManager.MANIFEST_FILE))
        return LoadedPluginDir(
            manifest = manifest,
            script = readBoundedText(scriptFile, MAX_SCRIPT_BYTES, PluginManager.SCRIPT_FILE),
        )
    }

    private fun loadAgentPluginV1(dir: File, pluginJsonFile: File): LoadedPluginDir {
        val pluginJsonText = readBoundedText(pluginJsonFile, MAX_MANIFEST_BYTES, PLUGIN_JSON)
        val std = try {
            json.decodeFromString(StandardPluginJson.serializer(), pluginJsonText)
        } catch (e: Throwable) {
            throw PluginException("plugin.json 解析失败：${e.message ?: "格式错误"}")
        }
        val schema = std.schema.trim()
        if (!schema.contains("agent-plugins.org/schemas/1.0.0/")) {
            throw PluginException("plugin.json 的 \$schema 必须声明 Agent Plugins 1.0.0：$schema")
        }
        val stdName = std.name.trim()
        if (stdName.isEmpty()) throw PluginException("plugin.json 缺少必填字段 name")

        val mioDir = File(dir, MIO_NAMESPACE)
        val extFile = File(mioDir, EXTENSION_JSON)
        val hasMioDir = mioDir.isDirectory
        val ext = if (extFile.isFile) {
            val extText = readBoundedText(extFile, MAX_MANIFEST_BYTES, "$MIO_NAMESPACE/$EXTENSION_JSON")
            try {
                json.decodeFromString(MioExtensionJson.serializer(), extText)
            } catch (e: Throwable) {
                throw PluginException("$MIO_NAMESPACE/$EXTENSION_JSON 解析失败：${e.message ?: "格式错误"}")
            }
        } else {
            MioExtensionJson()
        }
        val hasMioExt = hasMioDir || extFile.isFile
        val canonicalId = ext.id?.trim()?.takeIf { it.isNotEmpty() } ?: slugifyPluginId(stdName)
        val displayName = ext.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: stdName
        val (entryRel, scriptText) = resolveEntryScript(dir, mioDir, hasMioExt, ext)
        val normalizedUi = ext.ui?.let { ui ->
            val rawEntry = ui.entry.trim()
            val fixedEntry = if (rawEntry.startsWith("$MIO_NAMESPACE/") || File(dir, rawEntry).isFile) {
                rawEntry
            } else {
                "$MIO_NAMESPACE/$rawEntry"
            }
            ui.copy(entry = fixedEntry)
        }
        val mcpServers = parseMcpJson(dir, canonicalId, displayName)
        val manifest = PluginManifest(
            id = canonicalId,
            name = displayName,
            version = std.version?.trim()?.takeIf { it.isNotEmpty() } ?: "1.0.0",
            description = std.description.orEmpty(),
            schema = schema,
            entry = entryRel,
            hasMioExtension = hasMioExt,
            mcpServers = mcpServers,
            permissions = ext.permissions,
            settings = ext.settings,
            tools = ext.tools,
            runtime = ext.runtime,
            hooks = ext.hooks,
            commands = ext.commands,
            ui = normalizedUi,
        )
        PluginManifestParser.validate(manifest)
        return LoadedPluginDir(manifest = manifest, script = scriptText)
    }

    private fun resolveEntryScript(
        dir: File,
        mioDir: File,
        hasMioExt: Boolean,
        ext: MioExtensionJson,
    ): Pair<String, String> {
        if (!hasMioExt) return "" to ""
        val needsScript = ext.tools.isNotEmpty() || ext.hooks.isNotEmpty() || ext.runtime != null || ext.commands.isNotEmpty()
        val raw = ext.entry?.trim().orEmpty()
        val relInsideNs = if (raw.isNotEmpty()) {
            if (raw.startsWith("/") || raw.contains("\\") || raw.contains("..")) {
                throw PluginException("插件入口路径不安全：$raw")
            }
            raw.removePrefix("$MIO_NAMESPACE/")
        } else {
            PluginManager.SCRIPT_FILE
        }
        val candidate = File(mioDir, relInsideNs)
        val rootCanon = dir.canonicalFile
        val candCanon = candidate.canonicalFile
        if (!candCanon.path.startsWith(rootCanon.path + File.separator)) {
            throw PluginException("插件入口路径越界：$relInsideNs")
        }
        if (!candidate.isFile) {
            if (needsScript) throw PluginException("缺少入口脚本 $MIO_NAMESPACE/$relInsideNs")
            return "" to ""
        }
        return "$MIO_NAMESPACE/$relInsideNs" to readBoundedText(candidate, MAX_SCRIPT_BYTES, "$MIO_NAMESPACE/$relInsideNs")
    }

    private fun parseMcpJson(dir: File, pluginId: String, pluginName: String): List<McpServer> {
        val file = File(dir, MCP_JSON)
        if (!file.isFile) return emptyList()
        val mcpText = readBoundedText(file, MAX_MANIFEST_BYTES, MCP_JSON)
        val parsed = try {
            json.decodeFromString(StandardMcpJson.serializer(), mcpText)
        } catch (e: Throwable) {
            throw PluginException("mcp.json 解析失败：${e.message ?: "格式错误"}")
        }
        return parsed.mcpServers.map { (key, item) ->
            val transport = when (item.transport?.trim()?.lowercase()) {
                "stdio" -> McpTransport.STDIO
                "sse" -> McpTransport.SSE
                "http", "streamable_http", "streamable-http" -> McpTransport.HTTP
                else -> if (item.command.isNotBlank()) McpTransport.STDIO else McpTransport.HTTP
            }
            val headersJson = if (item.headers.isEmpty()) "" else json.encodeToString(item.headers)
            McpServer(
                id = "plugin:$pluginId:$key",
                name = "$pluginName / $key",
                transport = transport,
                url = item.url.trim(),
                command = item.command.trim(),
                args = item.args,
                headersJson = headersJson,
                enabled = true,
            )
        }
    }

    private fun readBoundedText(file: File, maxBytes: Int, label: String): String {
        if (file.length() > maxBytes.toLong()) {
            throw PluginException("插件文件 $label 超过安全大小上限（${maxBytes / (1024 * 1024)} MiB）")
        }
        val out = ByteArrayOutputStream(minOf(file.length().coerceAtLeast(0L), maxBytes.toLong()).toInt())
        val buf = ByteArray(16 * 1024)
        var total = 0
        file.inputStream().use { input ->
            while (true) {
                val want = minOf(buf.size, maxBytes + 1 - total)
                val n = input.read(buf, 0, want)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    throw PluginException("插件文件 $label 超过安全大小上限（${maxBytes / (1024 * 1024)} MiB）")
                }
                out.write(buf, 0, n)
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun slugifyPluginId(name: String): String {
        val cleaned = buildString {
            for (ch in name.lowercase()) {
                append(if (ch in 'a'..'z' || ch in '0'..'9') ch else '_')
            }
        }.trim('_').replace(Regex("_+"), "_")
        val prefixed = if (cleaned.isEmpty() || cleaned[0] !in 'a'..'z') "p_$cleaned" else cleaned
        return prefixed.take(64)
    }
}
