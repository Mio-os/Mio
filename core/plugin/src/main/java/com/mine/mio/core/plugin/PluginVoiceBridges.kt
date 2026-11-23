package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAsrInput
import com.mine.mio.core.domain.tool.PluginAsrResult
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginTtsInput
import com.mine.mio.core.domain.tool.PluginTtsResult
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginVoiceProfileSummary
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

// 语音权限门控桥（core:plugin）：仅声明 "voice" 权限时挂载 mio.voice。
internal object PluginVoiceBridges {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val profileListSerializer = ListSerializer(PluginVoiceProfileSummary.serializer())

    fun forPlugin(manifest: PluginManifest, api: PluginVoiceApi?): Map<String, PluginBridge> {
        if (api == null || PluginPermission.VOICE.key !in manifest.permissions) return emptyMap()
        return mapOf(
            "__mio_voice_profiles" to PluginBridge {
                json.encodeToString(profileListSerializer, runBlocking { api.listProfiles() })
            },
            "__mio_voice_tts" to PluginBridge { args ->
                val raw = args.getOrNull(0).orEmpty()
                val input = runCatching { json.decodeFromString(PluginTtsInput.serializer(), raw) }
                    .getOrElse { throw PluginException("mio.voice.tts 参数非法：${it.message}") }
                json.encodeToString(PluginTtsResult.serializer(), runBlocking { api.synthesize(input) })
            },
            "__mio_voice_asr" to PluginBridge { args ->
                val raw = args.getOrNull(0).orEmpty()
                val input = runCatching { json.decodeFromString(PluginAsrInput.serializer(), raw) }
                    .getOrElse { throw PluginException("mio.voice.asr 参数非法：${it.message}") }
                json.encodeToString(PluginAsrResult.serializer(), runBlocking { api.transcribe(input) })
            },
        )
    }

    val MIO_VOICE_PREAMBLE: String = """
        if (__mio_has("__mio_voice_profiles")) {
          mio.voice = {
            profiles: async () => JSON.parse(await __mio_call("__mio_voice_profiles", [])),
            tts: async (textOrOpts, opts) => {
              const req = typeof textOrOpts === "string"
                ? { text: textOrOpts, profileId: opts?.profileId || null, voice: opts?.voice || null, format: opts?.format || null, instruction: opts?.instruction || null }
                : (textOrOpts || {});
              return JSON.parse(await __mio_call("__mio_voice_tts", [JSON.stringify(req)]));
            },
            asr: async (b64OrOpts, opts) => {
              const req = typeof b64OrOpts === "string"
                ? { audioBase64: b64OrOpts, fileName: opts?.fileName || "audio.wav", language: opts?.language || "", prompt: opts?.prompt || "", profileId: opts?.profileId || null }
                : (b64OrOpts || {});
              return JSON.parse(await __mio_call("__mio_voice_asr", [JSON.stringify(req)]));
            }
          };
        }
    """.trimIndent()
}
