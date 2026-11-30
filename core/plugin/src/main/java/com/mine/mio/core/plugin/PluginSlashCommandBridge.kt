package com.mine.mio.core.plugin

import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.domain.command.SlashCommandRegistration
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.core.domain.command.SlashCommandSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// JS 插件斜杠命令热同步桥：
// 监听 PluginManager 插件列表与配置版本变化，自动将已启用插件的 manifest.commands 注册到 SlashCommandRegistry，
// 停用/卸载时立即热注销；插件处理器返回纯文本时短路 Reply，也可返回 {"action":"expand","prompt":"...","additions":[...]} 展开提示词。
class PluginSlashCommandBridge(
    private val pluginManager: PluginManager,
    private val registry: SlashCommandRegistry,
    scope: CoroutineScope,
) : AutoCloseable {

    private val lock = Any()
    private val activeRegistrations = mutableListOf<SlashCommandRegistration>()
    private val observerJob: Job

    init {
        syncNow(pluginManager.plugins.value)
        observerJob = scope.launch {
            combine(pluginManager.plugins, pluginManager.configVersion) { plugins, _ -> plugins }
                .drop(1)
                .collect { syncNow(pluginManager.plugins.value) }
        }
    }

    fun syncNow(plugins: List<InstalledPlugin> = pluginManager.plugins.value) {
        synchronized(lock) {
            activeRegistrations.forEach { it.unregister() }
            activeRegistrations.clear()
            plugins
                .filter { it.enabled && it.manifest.commands.isNotEmpty() }
                .forEach { plugin ->
                    plugin.manifest.commands.forEach { spec ->
                        val normalized = SlashCommandRegistry.normalizeName(spec.name) ?: return@forEach
                        val cmd = SlashCommand(
                            name = normalized,
                            description = spec.description.ifBlank { "来自插件「${plugin.manifest.name}」" },
                            usage = "/$normalized [参数]",
                            source = SlashCommandSource.PLUGIN,
                            ownerId = plugin.manifest.id,
                            execute = { ctx ->
                                val raw = pluginManager.invokeCommand(spec.name, ctx.args, ctx.sessionId)
                                decodePluginCommandOutput(spec.name, raw)
                            },
                        )
                        activeRegistrations += registry.register(cmd)
                    }
                }
        }
    }

    override fun close() {
        observerJob.cancel()
        synchronized(lock) {
            activeRegistrations.forEach { it.unregister() }
            activeRegistrations.clear()
        }
    }

    private fun decodePluginCommandOutput(commandName: String, raw: String?): SlashCommandResult {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return SlashCommandResult.Reply("命令 `/$commandName` 已执行。")
        if (text.startsWith('{') && text.endsWith('}')) {
            val parsed = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            if (parsed != null) {
                val action = (parsed["action"] as? JsonPrimitive)?.contentOrNull?.lowercase()
                when (action) {
                    "pass" -> return SlashCommandResult.Pass
                    "expand" -> {
                        val prompt = (parsed["prompt"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        val additions = (parsed["additions"] as? JsonArray)
                            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
                            .orEmpty()
                        return SlashCommandResult.ExpandPrompt(inputText = prompt, promptAdditions = additions)
                    }
                    "reply" -> {
                        val reply = (parsed["text"] as? JsonPrimitive)?.contentOrNull
                        if (!reply.isNullOrBlank()) return SlashCommandResult.Reply(reply)
                    }
                }
            }
        }
        return SlashCommandResult.Reply(text)
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
