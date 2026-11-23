package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBase64Dto
import com.mine.mio.core.domain.tool.PluginMediaInfoDto
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginVideoBase64Dto
import com.mine.mio.core.domain.tool.PluginVideoInfoDto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

// 媒体权限门控桥（core:plugin）：media.read 挂载图片只读；media.write 挂载导入/删图与视频导出。
internal object PluginMediaBridges {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val strListSerializer = ListSerializer(String.serializer())

    @Serializable
    private data class ImportImageArgs(val base64: String, val name: String = "plugin.png")

    fun forPlugin(manifest: PluginManifest, api: PluginMediaApi?): Map<String, PluginBridge> {
        if (api == null) return emptyMap()
        val perms = manifest.permissions.toSet()
        return buildMap {
            if (PluginPermission.MEDIA_READ.key in perms) {
                put("__mio_media_info", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.info")
                    json.encodeToString(PluginMediaInfoDto.serializer(), runBlocking { api.getInfo(ref) })
                })
                put("__mio_media_outbound_url", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.outboundUrl")
                    json.encodeToString(String.serializer().nullable, runBlocking { api.outboundUrl(ref) })
                })
                put("__mio_media_to_base64", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.toBase64")
                    json.encodeToString(PluginMediaBase64Dto.serializer(), runBlocking { api.toBase64(ref) })
                })
            }
            if (PluginPermission.MEDIA_WRITE.key in perms) {
                put("__mio_media_import_image", PluginBridge { args ->
                    val raw = args.getOrNull(0).orEmpty()
                    val input = runCatching { json.decodeFromString(ImportImageArgs.serializer(), raw) }
                        .getOrElse { throw PluginException("mio.media.importImage 参数非法：${it.message}") }
                    runBlocking { api.importImage(input.base64, input.name) }
                })
                put("__mio_media_delete", PluginBridge { args ->
                    val raw = args.getOrNull(0).orEmpty()
                    val refs = runCatching { json.decodeFromString(strListSerializer, raw) }
                        .getOrElse { throw PluginException("mio.media.delete 参数必须为字符串数组") }
                    runBlocking { api.deleteImages(refs) }.toString()
                })
                put("__mio_media_video_info", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.videoInfo")
                    json.encodeToString(PluginVideoInfoDto.serializer().nullable, runBlocking { api.getVideoInfo(ref) })
                })
                put("__mio_media_video_to_base64", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.videoToBase64")
                    json.encodeToString(PluginVideoBase64Dto.serializer(), runBlocking { api.videoToBase64(ref) })
                })
            }
        }
    }

    private fun requireRef(args: List<String>, apiName: String): String {
        val ref = args.getOrNull(0).orEmpty().trim()
        if (ref.isBlank()) throw PluginException("$apiName 缺少参数 reference")
        return ref
    }

    val MIO_MEDIA_PREAMBLE: String = """
        (() => {
          const md = {};
          if (__mio_has("__mio_media_info")) {
            md.info = async (ref) => JSON.parse(await __mio_call("__mio_media_info", [String(ref ?? "")]));
            md.outboundUrl = async (ref) => JSON.parse(await __mio_call("__mio_media_outbound_url", [String(ref ?? "")]));
            md.toBase64 = async (ref) => JSON.parse(await __mio_call("__mio_media_to_base64", [String(ref ?? "")]));
          }
          if (__mio_has("__mio_media_import_image")) {
            md.importImage = async (base64, name) => {
              const req = (base64 && typeof base64 === "object") ? base64 : { base64: String(base64 ?? ""), name: name ? String(name) : "plugin.png" };
              return await __mio_call("__mio_media_import_image", [JSON.stringify(req)]);
            };
            md.delete = async (refs) => {
              const arr = Array.isArray(refs) ? refs : [String(refs ?? "")];
              return Number(await __mio_call("__mio_media_delete", [JSON.stringify(arr)]));
            };
            md.videoInfo = async (ref) => JSON.parse(await __mio_call("__mio_media_video_info", [String(ref ?? "")]));
            md.videoToBase64 = async (ref) => JSON.parse(await __mio_call("__mio_media_video_to_base64", [String(ref ?? "")]));
          }
          if (Object.keys(md).length > 0) mio.media = md;
        })();
    """.trimIndent()
}
