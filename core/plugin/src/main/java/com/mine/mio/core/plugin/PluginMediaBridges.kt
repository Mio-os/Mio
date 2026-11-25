package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBase64Dto
import com.mine.mio.core.domain.tool.PluginMediaInfoDto
import com.mine.mio.core.domain.tool.PluginMediaFileDto
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginVideoBase64Dto
import com.mine.mio.core.domain.tool.PluginVideoInfoDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

// 媒体权限门控桥：media.read 挂载图片/视频只读；media.write 保留视频读取契约及导入/删图。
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
                    json.encodeToString(PluginMediaInfoDto.serializer(), api.getInfo(ref))
                })
                put("__mio_media_outbound_url", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.outboundUrl")
                    json.encodeToString(String.serializer().nullable, api.outboundUrl(ref))
                })
                put("__mio_media_to_base64", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.toBase64")
                    json.encodeToString(PluginMediaBase64Dto.serializer(), api.toBase64(ref))
                })
            }
            if (PluginPermission.MEDIA_WRITE.key in perms) {
                put("__mio_media_import_image", PluginBridge { args ->
                    val raw = args.getOrNull(0).orEmpty()
                    val input = runCatching { json.decodeFromString(ImportImageArgs.serializer(), raw) }
                        .getOrElse { throw PluginException("mio.media.importImage 参数非法：${it.message}") }
                    api.importImage(input.base64, input.name)
                })
                put("__mio_media_delete", PluginBridge { args ->
                    val raw = args.getOrNull(0).orEmpty()
                    val refs = runCatching { json.decodeFromString(strListSerializer, raw) }
                        .getOrElse { throw PluginException("mio.media.delete 参数必须为字符串数组") }
                    api.deleteImages(refs).toString()
                })
            }
            if (PluginPermission.MEDIA_READ.key in perms || PluginPermission.MEDIA_WRITE.key in perms) {
                put("__mio_media_file_info", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.fileInfo")
                    requireRead(perms, ref)
                    json.encodeToString(PluginMediaFileDto.serializer(), api.fileInfo(ref))
                })
                put("__mio_media_file_digest", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.fileDigest")
                    requireRead(perms, ref)
                    api.fileDigest(ref, args.getOrNull(1)?.toLongOrNull() ?: error("缺少 offset"),
                        args.getOrNull(2)?.toLongOrNull() ?: error("缺少 length"))
                })
                put("__mio_media_video_info", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.videoInfo")
                    json.encodeToString(PluginVideoInfoDto.serializer().nullable, api.getVideoInfo(ref))
                })
                put("__mio_media_video_to_base64", PluginBridge { args ->
                    val ref = requireRef(args, "mio.media.videoToBase64")
                    json.encodeToString(PluginVideoBase64Dto.serializer(), api.videoToBase64(ref))
                })
            }
        }
    }

    private fun requireRef(args: List<String>, apiName: String): String {
        val ref = args.getOrNull(0).orEmpty().trim()
        if (ref.isBlank()) throw PluginException("$apiName 缺少参数 reference")
        return ref
    }

    internal fun requireRead(permissions: Collection<String>, reference: String) {
        if (PluginPermission.MEDIA_READ.key !in permissions &&
            !(PluginPermission.MEDIA_WRITE.key in permissions && reference.startsWith("mio-video://v1/"))) {
            throw PluginException("媒体读取需要 media.read 权限")
        }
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
          }
          if (__mio_has("__mio_media_video_info")) {
            md.fileInfo = async (ref) => JSON.parse(await __mio_call("__mio_media_file_info", [String(ref ?? "")]));
            md.fileDigest = async (ref, offset, length) => await __mio_call("__mio_media_file_digest", [String(ref ?? ""), String(offset), String(length)]);
            md.videoInfo = async (ref) => JSON.parse(await __mio_call("__mio_media_video_info", [String(ref ?? "")]));
            md.videoToBase64 = async (ref) => JSON.parse(await __mio_call("__mio_media_video_to_base64", [String(ref ?? "")]));
          }
          if (Object.keys(md).length > 0) mio.media = md;
        })();
    """.trimIndent()
}
