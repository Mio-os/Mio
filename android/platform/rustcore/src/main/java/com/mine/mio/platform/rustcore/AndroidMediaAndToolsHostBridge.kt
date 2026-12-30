package com.mine.mio.platform.rustcore

import android.media.MediaMetadataRetriever
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.validateHttpUrl
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 承载 Android `media`（EXIF 纠偏/缩放/HEIC 转码 + MP4 时长宽高探测）、
 * `webgrab`（离屏 WebView JS 抓取 + Google Lens 本地上传）、`system`（AlarmManager Doze 定时唤醒）桥接域。
 */
internal object AndroidMediaAndToolsHostBridge {

    private const val MAX_LENS_IMAGE_BYTES = 20 * 1024 * 1024
    private const val MAX_LENS_IMAGE_BASE64_CHARS = ((MAX_LENS_IMAGE_BYTES + 2) / 3) * 4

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
                val maxEdge = (payload.optInt("maxEdge") ?: 1568).coerceIn(64, 8192)
                val maxPixels = (payload.optLong("maxPixels") ?: 2_000_000L).coerceIn(4096L, 64_000_000L)
                val quality = (payload.optInt("quality") ?: 85).coerceIn(10, 100)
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
            val rawUrl = payload.str("url")
            validateHttpUrl(rawUrl, "url")?.let { error(it) }
            val text = fn(rawUrl.trim(), payload.str("format").ifBlank { "markdown" }).getOrThrow()
            JsonPrimitive(text)
        }
        "google_lens_upload" -> {
            val fn = lensUploader ?: error("Android GoogleLensUploader 未注入")
            val raw = payload.str("imageBase64").trim()
            if (raw.length > MAX_LENS_IMAGE_BASE64_CHARS) {
                error("Google Lens 图片超过 20 MiB 上限")
            }
            val bytes = Base64.getDecoder().decode(raw)
            if (bytes.size > MAX_LENS_IMAGE_BYTES) {
                error("Google Lens 图片超过 20 MiB 上限")
            }
            val text = fn(bytes).getOrThrow()
            JsonPrimitive(text)
        }
        else -> error("未知 webgrab 操作：$op")
    }

    fun handleSystem(
        op: String,
        payload: JsonObject,
        wakeupScheduler: ((Long?) -> Unit)?,
        workloadUpdater: ((activeTurns: Int, activeSubagents: Int, activeBackgroundJobs: Int) -> Unit)? = null,
    ): JsonElement = when (op) {
        "wakeup_available" -> JsonPrimitive(wakeupScheduler != null)
        "schedule_wakeup" -> {
            val fn = wakeupScheduler ?: return JsonPrimitive(false)
            val nextMs = payload.optLong("nextFireAtMs")
            fn(nextMs)
            JsonPrimitive(true)
        }
        "keepalive_available" -> JsonPrimitive(workloadUpdater != null)
        "update_workload" -> {
            val turns = (payload.optInt("activeTurns") ?: 0).coerceAtLeast(0)
            val subagents = (payload.optInt("activeSubagents") ?: 0).coerceAtLeast(0)
            val bgJobs = (payload.optInt("activeBackgroundJobs") ?: 0).coerceAtLeast(0)
            val fn = workloadUpdater ?: return JsonPrimitive(false)
            fn(turns, subagents, bgJobs)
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
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            MineLog.w("AndroidMediaHostBridge", "探测视频元数据失败（file=${file.name}）：${e.message}")
            Triple(0L, 0, 0)
        } finally {
            runCatching { retriever.release() }
                .onFailure { e -> MineLog.w("AndroidMediaHostBridge", "释放 MediaMetadataRetriever 失败：${e.message}") }
        }
    }
}
