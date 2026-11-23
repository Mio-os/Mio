package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginDirectedEvent
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeDescriptor
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json

// 插件后台运行适配器（core:plugin 实现 PluginRuntimeAdapter）：
// 仅负责把 manifest.runtime 映射为描述符并在 Rhino 沙箱内执行 onStart / onPoll / onEvent，零业务逻辑。
class PluginRuntimeBridge(
    private val pluginManager: PluginManager,
    scope: CoroutineScope,
    private val startSandbox: PluginSandbox = PluginSandbox(timeoutMs = HOOK_TIMEOUT_MS),
    private val pollSandbox: PluginSandbox = PluginSandbox(timeoutMs = POLL_TIMEOUT_MS),
    private val eventSandbox: PluginSandbox = PluginSandbox(timeoutMs = HOOK_TIMEOUT_MS),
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
        runHook(plugin, fn, startSandbox, extraBridges = emptyMap(), callArgExpr = "")
    }

    override suspend fun poll(pluginId: String) {
        val plugin = findEnabled(pluginId) ?: return
        val fn = plugin.manifest.runtime?.onPoll?.takeIf { it.isNotBlank() } ?: return
        runHook(plugin, fn, pollSandbox, extraBridges = emptyMap(), callArgExpr = "")
    }

    override suspend fun dispatchEvent(pluginId: String, event: PluginRuntimeEvent) {
        val plugin = findEnabled(pluginId) ?: return
        val fn = plugin.manifest.runtime?.onEvent?.takeIf { it.isNotBlank() } ?: return
        val payload = json.encodeToString(PluginRuntimeEvent.serializer(), event)
        runHook(
            plugin = plugin,
            fnName = fn,
            sandbox = eventSandbox,
            extraBridges = mapOf("__mio_runtime_event" to PluginBridge { payload }),
            callArgExpr = "JSON.parse(__mio_runtime_event())",
        )
    }

    private suspend fun runHook(
        plugin: InstalledPlugin,
        fnName: String,
        sandbox: PluginSandbox,
        extraBridges: Map<String, PluginBridge>,
        callArgExpr: String,
    ) {
        val bridges = pluginManager.bridgesFor(plugin.manifest) + extraBridges
        try {
            runInterruptible(Dispatchers.IO) {
                val callExpr = "${plugin.script}\n;$fnName($callArgExpr);"
                sandbox.execute(
                    script = callExpr,
                    scriptName = "${plugin.manifest.id}/$fnName.js",
                    bridges = bridges,
                    preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
                )
            }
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

    companion object {
        const val POLL_TIMEOUT_MS = 65_000L
        const val HOOK_TIMEOUT_MS = 35_000L
    }
}
