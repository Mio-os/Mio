package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAsrInput
import com.mine.mio.core.domain.tool.PluginAsrResult
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginTtsInput
import com.mine.mio.core.domain.tool.PluginTtsResult
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginVoiceProfileSummary
import kotlinx.serialization.builtins.ListSerializer

// 语音权限门控桥（core:plugin）：基于 PluginBridgeGroup 单源声明，仅声明 "voice" 权限时挂载 mio.voice。
internal object PluginVoiceBridges {
    private val json = PluginBridgeCodec.json
    private val profileListSerializer = ListSerializer(PluginVoiceProfileSummary.serializer())

    private fun groupFor(api: PluginVoiceApi?): PluginBridgeGroup = PluginBridgeGroup(
        namespace = "voice",
        methods = listOf(
            PluginBridgeMethod(
                method = "profiles",
                bridgeName = "__mio_voice_profiles",
                permission = PluginPermission.VOICE.key,
                argMode = PluginBridgeArgMode.NONE,
                handler = PluginBridge {
                    json.encodeToString(profileListSerializer, checkNotNull(api).listProfiles())
                },
            ),
            PluginBridgeMethod(
                method = "tts",
                bridgeName = "__mio_voice_tts",
                permission = PluginPermission.VOICE.key,
                customJs = { b ->
                    """async (textOrOpts, opts) => { const req = typeof textOrOpts === "string" ? { text: textOrOpts, profileId: opts?.profileId || null, voice: opts?.voice || null, format: opts?.format || null, instruction: opts?.instruction || null } : (textOrOpts || {}); return JSON.parse(await __mio_call("$b", [JSON.stringify(req)])); }"""
                },
                handler = PluginBridge { args ->
                    val input = PluginBridgeCodec.decodeRequired<PluginTtsInput>(args.getOrNull(0), "mio.voice.tts")
                    json.encodeToString(PluginTtsResult.serializer(), checkNotNull(api).synthesize(input))
                },
            ),
            PluginBridgeMethod(
                method = "asr",
                bridgeName = "__mio_voice_asr",
                permission = PluginPermission.VOICE.key,
                customJs = { b ->
                    """async (b64OrOpts, opts) => { const req = typeof b64OrOpts === "string" ? { audioBase64: b64OrOpts, fileName: opts?.fileName || "audio.wav", language: opts?.language || "", prompt: opts?.prompt || "", profileId: opts?.profileId || null } : (b64OrOpts || {}); return JSON.parse(await __mio_call("$b", [JSON.stringify(req)])); }"""
                },
                handler = PluginBridge { args ->
                    val input = PluginBridgeCodec.decodeRequired<PluginAsrInput>(args.getOrNull(0), "mio.voice.asr")
                    json.encodeToString(PluginAsrResult.serializer(), checkNotNull(api).transcribe(input))
                },
            ),
        ),
    )

    fun forPlugin(manifest: PluginManifest, api: PluginVoiceApi?): Map<String, PluginBridge> =
        if (api == null) emptyMap() else groupFor(api).toBridges(manifest.permissions)

    val MIO_VOICE_PREAMBLE: String = groupFor(null).generateJsPreamble()
}
