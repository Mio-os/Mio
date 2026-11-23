package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBase64Dto
import com.mine.mio.core.domain.tool.PluginMediaInfoDto
import com.mine.mio.core.domain.tool.PluginPermission
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

// 媒体只读权限门控桥（core:plugin）：仅在 manifest.permissions 声明 "media.read" 时挂载 mio.media。
internal object PluginMediaBridges {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun forPlugin(manifest: PluginManifest, api: PluginMediaApi?): Map<String, PluginBridge> {
        if (api == null || PluginPermission.MEDIA_READ.key !in manifest.permissions) return emptyMap()
        return mapOf(
            "__mio_media_info" to PluginBridge { args ->
                val ref = requireRef(args, "mio.media.info")
                json.encodeToString(PluginMediaInfoDto.serializer(), runBlocking { api.getInfo(ref) })
            },
            "__mio_media_outbound_url" to PluginBridge { args ->
                val ref = requireRef(args, "mio.media.outboundUrl")
                json.encodeToString(String.serializer().nullable, runBlocking { api.outboundUrl(ref) })
            },
            "__mio_media_to_base64" to PluginBridge { args ->
                val ref = requireRef(args, "mio.media.toBase64")
                json.encodeToString(PluginMediaBase64Dto.serializer(), runBlocking { api.toBase64(ref) })
            },
        )
    }

    private fun requireRef(args: List<String>, apiName: String): String {
        val ref = args.getOrNull(0).orEmpty().trim()
        if (ref.isBlank()) throw PluginException("$apiName 缺少参数 reference")
        return ref
    }

    val MIO_MEDIA_PREAMBLE: String = """
        if (typeof __mio_media_info === "function") {
          mio.media = {
            info: function(ref) { return JSON.parse(__mio_media_info(String(ref || ""))); },
            outboundUrl: function(ref) { return JSON.parse(__mio_media_outbound_url(String(ref || ""))); },
            toBase64: function(ref) { return JSON.parse(__mio_media_to_base64(String(ref || ""))); }
          };
        }
    """.trimIndent()
}
