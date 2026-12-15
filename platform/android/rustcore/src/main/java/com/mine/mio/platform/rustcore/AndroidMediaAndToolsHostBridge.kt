package com.mine.mio.platform.rustcore

import android.media.MediaMetadataRetriever
import com.mine.mio.core.domain.media.PlatformMediaCodec
import java.io.File
import java.util.Base64
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 承载 Android `media`（EXIF 纠偏/缩放/HEIC 转码 + MP4 时长宽高探测）、
 * `webgrab`（离屏 WebView JS 抓取 + Google Lens 本地上传）、`system`（AlarmManager Doze 定时唤醒）桥接域。
 */
internal object AndroidMediaAndToolsHostBridge {

    fun handleMedia(
        op: String,
        payload: JsonObject,
        codecProvider: () -> PlatformMediaCodec?,
    ): JsonElement {
        val codec = codecProvider()
        if (op == "available") return JsonPrimitive(codec != null)
        if (codec == null) error("AndroidMediaCodec 未注入")
        return when (op) {
            "encode_image" -> {
                val path = payload.str("path")
                val file = File(path)
                val maxEdge = payload.optInt("maxEdge") ?: 1568
                val maxPixels = payload.optLong("maxPixels") ?: 2_000_000L
                val quality = payload.optInt("quality") ?: 85
                val encoded = codec.encodeJpeg(
                    file = file,
                    maxEdge = maxEdge,
                    maxPixels = maxPixels,
                    quality = quality,
                    normalizeExif = true,
                ) ?: return JsonNull
                buildJsonObject {
                    put("mime", encoded.mimeType)
                    put("base64", Base64.getEncoder().encodeToString(encoded.bytes))
                }
            }
            "inspect_video" -> {
                val file = File(payload.str("path"))
                val readable = codec.isVideoReadable(file)
                if (!readable) {
                    return buildJsonObject {
                        put("readable", false)
                        put("durationMs", 0L)
                        put("width", 0)
                        put("height", 0)
                    }
                }
                val (durationMs, width, height) = probeVideoMetadata(file)
                buildJsonObject {
                    put("readable", true)
                    put("durationMs", durationMs)
                    put("width", width)
                    put("height", height)
                }
            }
            else -> error("未知 media 操作：$op")
        }
    }

    suspend fun handleWebGrab(
        op: String,
        payload: JsonObject,
        pageFetcher: (suspend (url: String, format: String) -> Result<String>)?,
        lensUploader: (suspend (ByteArray) -> Result<String>)?,
    ): JsonElement = when (op) {
        "available" -> JsonPrimitive(pageFetcher != null || lensUploader != null)
        "fetch_page" -> {
            val fn = pageFetcher ?: error("Android WebGrabEngine 未注入")
            val text = fn(payload.str("url"), payload.str("format").ifBlank { "markdown" }).getOrThrow()
            JsonPrimitive(text)
        }
        "google_lens_upload" -> {
            val fn = lensUploader ?: error("Android GoogleLensUploader 未注入")
            val bytes = Base64.getDecoder().decode(payload.str("imageBase64").trim())
            val text = fn(bytes).getOrThrow()
            JsonPrimitive(text)
        }
        else -> error("未知 webgrab 操作：$op")
    }

    fun handleSystem(
        op: String,
        payload: JsonObject,
        wakeupScheduler: ((Long?) -> Unit)?,
    ): JsonElement = when (op) {
        "wakeup_available" -> JsonPrimitive(wakeupScheduler != null)
        "schedule_wakeup" -> {
            val fn = wakeupScheduler ?: return JsonPrimitive(false)
            val nextMs = payload["nextFireAtMs"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull
            fn(nextMs)
            JsonPrimitive(true)
        }
        else -> error("未知 system 操作：$op")
    }

    private fun probeVideoMetadata(file: File): Triple<Long, Int, Int> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val (w, h) = if (rot == 90 || rot == 270) rawH to rawW else rawW to rawH
            Triple(duration, w, h)
        } catch (_: Throwable) {
            Triple(0L, 0, 0)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()
    private fun JsonObject.optInt(key: String): Int? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull
    private fun JsonObject.optLong(key: String): Long? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull
}
