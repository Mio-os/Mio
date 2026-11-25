package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginDirectedEvent
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeDescriptor
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json

// 插件后台运行适配器（core:plugin 实现 PluginRuntimeAdapter）：
// 仅负责把 manifest.runtime 映射为描述符并在隔离 V8 沙箱内执行 async/sync onStart / onPoll / onEvent，零业务逻辑。
class PluginRuntimeBridge(
    private val pluginManager: PluginManager,
    scope: CoroutineScope,
    private val engine: PluginJsEngine? = null,
    private val hookTimeoutMs: Long = PluginJsEngine.HOOK_TIMEOUT_MS,
    private val pollTimeoutMs: Long = PluginJsEngine.POLL_TIMEOUT_MS,
    private val mediaOutputTimeoutMs: Long = PluginJsEngine.MEDIA_OUTPUT_TIMEOUT_MS,
) : PluginRuntimeAdapter {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override val descriptors: StateFlow<List<PluginRuntimeDescriptor>> =
        combine(pluginManager.plugins, pluginManager.configVersion) { plugins, revision ->
            plugins.mapNotNull { toDescriptor(it, revision) }
        }.stateIn(scope, SharingStarted.Eagerly, buildDescriptors(pluginManager.plugins.value, pluginManager.configVersion.value))

    override val directedEvents: Flow<PluginDirectedEvent> = pluginManager.webSocketHub.events

    override fun stop(pluginId: String) {
        pluginManager.webSocketHub.closeAllForPlugin(pluginId)
    }

    override suspend fun start(pluginId: String) {
        val plugin = findEnabled(pluginId) ?: return
        val fn = plugin.manifest.runtime?.onStart?.takeIf { it.isNotBlank() } ?: return
        runHook(plugin, fn, hookTimeoutMs, "$fn()")
    }

    override suspend fun poll(pluginId: String) {
        val plugin = findEnabled(pluginId) ?: return
        val fn = plugin.manifest.runtime?.onPoll?.takeIf { it.isNotBlank() } ?: return
        runHook(plugin, fn, pollTimeoutMs, "$fn()")
    }

    override suspend fun dispatchEvent(pluginId: String, event: PluginRuntimeEvent) {
        val plugin = findEnabled(pluginId) ?: return
        val fn = plugin.manifest.runtime?.onEvent?.takeIf { it.isNotBlank() } ?: return
        val payloadLiteral = PluginJsEngine.jsStringLiteral(json.encodeToString(PluginRuntimeEvent.serializer(), event))
        val timeout = if (event.type == com.mine.mio.core.domain.tool.PluginRuntimeEventTypes.OUTPUT_READY &&
            event.artifacts.isNotEmpty()) mediaOutputTimeoutMs else hookTimeoutMs
        runHook(plugin, fn, timeout, "$fn(JSON.parse($payloadLiteral))")
    }

    private suspend fun runHook(
        plugin: InstalledPlugin,
        fnName: String,
        timeoutMs: Long,
        entryExpression: String,
    ) {
        val activeEngine = engine ?: pluginManager.requireJsEngine()
        val bridges = pluginManager.bridgesFor(plugin.manifest)
        try {
            activeEngine.execute(
                script = plugin.script,
                scriptName = "${plugin.manifest.id}/$fnName.js",
                bridges = bridges,
                preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
                entryExpression = entryExpression,
                timeoutMs = timeoutMs,
            )
        } catch (e: CancellationException) {
            throw e
        }
    }

    private fun findEnabled(pluginId: String): InstalledPlugin? =
        pluginManager.plugins.value.firstOrNull { it.manifest.id == pluginId && it.enabled }

    private fun buildDescriptors(plugins: List<InstalledPlugin>, revision: Long): List<PluginRuntimeDescriptor> =
        plugins.mapNotNull { toDescriptor(it, revision) }

    private fun toDescriptor(plugin: InstalledPlugin, revision: Long): PluginRuntimeDescriptor? {
        val rt = plugin.manifest.runtime ?: return null
        val resolved = pluginManager.storage.resolvedConfig(plugin.manifest)
        val missing = plugin.manifest.settings
            .filter { it.required && resolved[it.key].isNullOrBlank() }
            .map { it.displayLabel }
        return PluginRuntimeDescriptor(
            pluginId = plugin.manifest.id,
            pluginName = plugin.manifest.name,
            enabled = plugin.enabled,
            hasOnStart = !rt.onStart.isNullOrBlank(),
            hasOnPoll = !rt.onPoll.isNullOrBlank(),
            hasOnEvent = !rt.onEvent.isNullOrBlank(),
            pollIntervalMs = rt.pollIntervalMs.coerceAtLeast(500L),
            subscribedEvents = rt.events.toSet(),
            permissions = plugin.manifest.permissions.toSet(),
            missingRequiredSettings = missing,
            configRevision = revision,
        )
    }
}
