package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.ChannelInboundMessage
import com.mine.mio.core.domain.tool.ChannelOutboundMessage
import com.mine.mio.core.domain.tool.ChannelPluginDescriptor
import com.mine.mio.core.domain.tool.ChannelSessionRef
import com.mine.mio.core.domain.tool.ChannelTargetBinding
import com.mine.mio.core.domain.tool.PluginChannelAdapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json

// 插件通道运行时适配（core:plugin 实现 PluginChannelAdapter）：
// 仅负责把 manifest.channel 映射成描述符并在沙箱内调用 poll / send，不含任何路由/缓冲/内核私有逻辑。
class PluginChannelRuntime(
    private val pluginManager: PluginManager,
    scope: CoroutineScope,
    private val pollSandbox: PluginSandbox = PluginSandbox(timeoutMs = POLL_TIMEOUT_MS),
    private val sendSandbox: PluginSandbox = PluginSandbox(timeoutMs = SEND_TIMEOUT_MS),
) : PluginChannelAdapter {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override val descriptors: StateFlow<List<ChannelPluginDescriptor>> =
        combine(pluginManager.plugins, pluginManager.configVersion) { plugins, revision ->
            plugins.mapNotNull { plugin -> toDescriptor(plugin, revision) }
        }.stateIn(scope, SharingStarted.Eagerly, buildDescriptors(pluginManager.plugins.value, pluginManager.configVersion.value))

    override suspend fun poll(
        pluginId: String,
        onEmit: (ChannelInboundMessage) -> Unit,
        onResetSession: (ChannelSessionRef) -> Boolean,
        onStop: (ChannelSessionRef) -> Boolean,
    ) {
        val plugin = pluginManager.plugins.value.firstOrNull { it.manifest.id == pluginId && it.enabled } ?: return
        val channel = plugin.manifest.channel ?: return
        val baseBridges = pluginManager.bridgesFor(plugin.manifest)
        val channelBridges = baseBridges + mapOf(
            "__mio_channel_emit" to PluginBridge { args ->
                val msg = parseInbound(args.getOrNull(0).orEmpty())
                onEmit(msg)
                "ok"
            },
            "__mio_channel_reset" to PluginBridge { args ->
                val ref = parseSessionRef(args.getOrNull(0).orEmpty())
                if (onResetSession(ref)) "true" else "false"
            },
            "__mio_channel_stop" to PluginBridge { args ->
                val ref = parseSessionRef(args.getOrNull(0).orEmpty())
                if (onStop(ref)) "true" else "false"
            },
        )
        try {
            runInterruptible(Dispatchers.IO) {
                val callExpr = "${plugin.script}\n;${channel.poll}();"
                pollSandbox.execute(
                    script = callExpr,
                    scriptName = "${plugin.manifest.id}/${channel.poll}.js",
                    bridges = channelBridges,
                    preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
                )
            }
        } catch (e: CancellationException) {
            throw e
        }
    }

    override suspend fun send(pluginId: String, outbound: ChannelOutboundMessage) {
        val plugin = pluginManager.plugins.value.firstOrNull { it.manifest.id == pluginId && it.enabled } ?: return
        val channel = plugin.manifest.channel ?: return
        val payload = json.encodeToString(ChannelOutboundMessage.serializer(), outbound)
        val bridges = pluginManager.bridgesFor(plugin.manifest) + (
            "__mio_channel_outbound" to PluginBridge { payload }
            )
        try {
            runInterruptible(Dispatchers.IO) {
                val callExpr = "${plugin.script}\n;${channel.send}(JSON.parse(__mio_channel_outbound()));"
                sendSandbox.execute(
                    script = callExpr,
                    scriptName = "${plugin.manifest.id}/${channel.send}.js",
                    bridges = bridges,
                    preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
                )
            }
        } catch (e: CancellationException) {
            throw e
        }
    }

    private fun parseInbound(rawJson: String): ChannelInboundMessage {
        if (rawJson.isBlank()) throw PluginException("mio.channel.emit 缺少消息参数")
        val msg = try {
            json.decodeFromString(ChannelInboundMessage.serializer(), rawJson)
        } catch (e: Throwable) {
            throw PluginException("mio.channel.emit 参数格式非法：${e.message ?: "JSON 错误"}")
        }
        if (msg.chatId.isBlank()) throw PluginException("mio.channel.emit 缺少 chatId")
        return msg
    }

    private fun parseSessionRef(rawJson: String): ChannelSessionRef {
        if (rawJson.isBlank()) throw PluginException("mio.channel 会话定位参数不能为空")
        val ref = try {
            json.decodeFromString(ChannelSessionRef.serializer(), rawJson)
        } catch (e: Throwable) {
            throw PluginException("mio.channel 会话定位参数格式非法：${e.message ?: "JSON 错误"}")
        }
        if (ref.chatId.isBlank()) throw PluginException("mio.channel 会话定位缺少 chatId")
        return ref
    }

    private fun buildDescriptors(plugins: List<InstalledPlugin>, revision: Long): List<ChannelPluginDescriptor> =
        plugins.mapNotNull { toDescriptor(it, revision) }

    private fun toDescriptor(plugin: InstalledPlugin, revision: Long): ChannelPluginDescriptor? {
        val ch = plugin.manifest.channel ?: return null
        val resolved = pluginManager.storage.resolvedConfig(plugin.manifest)
        val missing = plugin.manifest.settings
            .filter { it.required && resolved[it.key].isNullOrBlank() }
            .map { it.displayLabel }
        val target = resolveTargetBinding(plugin.manifest, resolved)
        return ChannelPluginDescriptor(
            pluginId = plugin.manifest.id,
            pluginName = plugin.manifest.name,
            enabled = plugin.enabled,
            pollIntervalMs = ch.pollIntervalMs.coerceAtLeast(500L),
            defaultScope = ch.defaultScope,
            defaultGroupTrigger = ch.defaultGroupTrigger,
            historyLimit = ch.historyLimit.coerceIn(0, 200),
            keywords = ch.keywords,
            missingRequiredSettings = missing,
            targetBinding = target,
            configRevision = revision,
        )
    }

    private fun resolveTargetBinding(
        manifest: PluginManifest,
        resolved: Map<String, String>,
    ): ChannelTargetBinding? {
        val sessionSetting = manifest.settings.firstOrNull {
            it.type == PluginSettingType.SESSION && !resolved[it.key].isNullOrBlank()
        }
        if (sessionSetting != null) {
            return ChannelTargetBinding.Session(resolved.getValue(sessionSetting.key))
        }
        val assistantSetting = manifest.settings.firstOrNull {
            it.type == PluginSettingType.ASSISTANT && !resolved[it.key].isNullOrBlank()
        }
        if (assistantSetting != null) {
            return ChannelTargetBinding.Assistant(resolved.getValue(assistantSetting.key))
        }
        return null
    }

    companion object {
        const val POLL_TIMEOUT_MS = 65_000L
        const val SEND_TIMEOUT_MS = 35_000L
    }
}
