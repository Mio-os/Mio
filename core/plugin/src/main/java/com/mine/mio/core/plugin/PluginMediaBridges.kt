package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBase64Dto
import com.mine.mio.core.domain.tool.PluginMediaFileDto
import com.mine.mio.core.domain.tool.PluginMediaInfoDto
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginVideoBase64Dto
import com.mine.mio.core.domain.tool.PluginVideoInfoDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

// 媒体权限门控桥：基于 PluginBridgeGroup 单源声明，media.read 挂载图片/视频只读，media.write 保留视频读取及导入/删图。
internal object PluginMediaBridges {
    private val json = PluginBridgeCodec.json
    private val strListSerializer = ListSerializer(String.serializer())
    private val readOrWrite = setOf(PluginPermission.MEDIA_READ.key, PluginPermission.MEDIA_WRITE.key)

    @Serializable
    private data class ImportImageArgs(val base64: String, val name: String = "plugin.png")

    private fun groupFor(perms: Set<String>, api: PluginMediaApi?): PluginBridgeGroup = PluginBridgeGroup(
        namespace = "media",
        methods = listOf(
            PluginBridgeMethod("info", "__mio_media_info", PluginPermission.MEDIA_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                handler = PluginBridge { args ->
                    val ref = PluginBridgeCodec.requireArg(args, 0, "mio.media.info", "reference")
                    json.encodeToString(PluginMediaInfoDto.serializer(), checkNotNull(api).getInfo(ref))
                }),
            PluginBridgeMethod("outboundUrl", "__mio_media_outbound_url", PluginPermission.MEDIA_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                handler = PluginBridge { args ->
                    val ref = PluginBridgeCodec.requireArg(args, 0, "mio.media.outboundUrl", "reference")
                    json.encodeToString(String.serializer().nullable, checkNotNull(api).outboundUrl(ref))
                }),
            PluginBridgeMethod("toBase64", "__mio_media_to_base64", PluginPermission.MEDIA_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                handler = PluginBridge { args ->
                    val ref = PluginBridgeCodec.requireArg(args, 0, "mio.media.toBase64", "reference")
                    json.encodeToString(PluginMediaBase64Dto.serializer(), checkNotNull(api).toBase64(ref))
                }),
            PluginBridgeMethod(
                method = "importImage",
                bridgeName = "__mio_media_import_image",
                permission = PluginPermission.MEDIA_WRITE.key,
                customJs = { b ->
                    """async (base64, name) => { const req = (base64 && typeof base64 === "object") ? base64 : { base64: String(base64 ?? ""), name: name ? String(name) : "plugin.png" }; return await __mio_call("$b", [JSON.stringify(req)]); }"""
                },
                handler = PluginBridge { args ->
                    val input = PluginBridgeCodec.decodeRequired<ImportImageArgs>(args.getOrNull(0), "mio.media.importImage")
                    checkNotNull(api).importImage(input.base64, input.name)
                },
            ),
            PluginBridgeMethod(
                method = "delete",
                bridgeName = "__mio_media_delete",
                permission = PluginPermission.MEDIA_WRITE.key,
                customJs = { b ->
                    """async (refs) => { const arr = Array.isArray(refs) ? refs : [String(refs ?? "")]; return Number(await __mio_call("$b", [JSON.stringify(arr)])); }"""
                },
                handler = PluginBridge { args ->
                    val raw = args.getOrNull(0).orEmpty()
                    val refs = runCatching { json.decodeFromString(strListSerializer, raw) }
                        .getOrElse { throw PluginException("mio.media.delete 参数必须为字符串数组") }
                    checkNotNull(api).deleteImages(refs).toString()
                },
            ),
            PluginBridgeMethod("fileInfo", "__mio_media_file_info", anyOfPermissions = readOrWrite, argMode = PluginBridgeArgMode.STRING_ARGS,
                handler = PluginBridge { args ->
                    val ref = PluginBridgeCodec.requireArg(args, 0, "mio.media.fileInfo", "reference")
                    requireRead(perms, ref)
                    json.encodeToString(PluginMediaFileDto.serializer(), checkNotNull(api).fileInfo(ref))
                }),
            PluginBridgeMethod("fileDigest", "__mio_media_file_digest", anyOfPermissions = readOrWrite,
                argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.RAW,
                handler = PluginBridge { args ->
                    val ref = PluginBridgeCodec.requireArg(args, 0, "mio.media.fileDigest", "reference")
                    requireRead(perms, ref)
                    checkNotNull(api).fileDigest(
                        ref,
                        args.getOrNull(1)?.toLongOrNull() ?: error("缺少 offset"),
                        args.getOrNull(2)?.toLongOrNull() ?: error("缺少 length"),
                    )
                }),
            PluginBridgeMethod("videoInfo", "__mio_media_video_info", anyOfPermissions = readOrWrite, argMode = PluginBridgeArgMode.STRING_ARGS,
                handler = PluginBridge { args ->
                    val ref = PluginBridgeCodec.requireArg(args, 0, "mio.media.videoInfo", "reference")
                    json.encodeToString(PluginVideoInfoDto.serializer().nullable, checkNotNull(api).getVideoInfo(ref))
                }),
            PluginBridgeMethod("videoToBase64", "__mio_media_video_to_base64", anyOfPermissions = readOrWrite, argMode = PluginBridgeArgMode.STRING_ARGS,
                handler = PluginBridge { args ->
                    val ref = PluginBridgeCodec.requireArg(args, 0, "mio.media.videoToBase64", "reference")
                    json.encodeToString(PluginVideoBase64Dto.serializer(), checkNotNull(api).videoToBase64(ref))
                }),
        ),
    )

    fun forPlugin(manifest: PluginManifest, api: PluginMediaApi?): Map<String, PluginBridge> =
        if (api == null) emptyMap() else groupFor(manifest.permissions.toSet(), api).toBridges(manifest.permissions)

    internal fun requireRead(permissions: Collection<String>, reference: String) {
        if (PluginPermission.MEDIA_READ.key !in permissions &&
            !(PluginPermission.MEDIA_WRITE.key in permissions && reference.startsWith("mio-video://v1/"))) {
            throw PluginException("媒体读取需要 media.read 权限")
        }
    }

    val MIO_MEDIA_PREAMBLE: String = groupFor(emptySet(), null).generateJsPreamble()
}
