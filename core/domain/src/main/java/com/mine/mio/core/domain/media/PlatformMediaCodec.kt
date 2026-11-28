package com.mine.mio.core.domain.media

import java.io.File

// 图片基础尺寸探测结果（纯元数据，不要求完整解码像素）。
data class ImageBounds(
    val width: Int,
    val height: Int,
    val mimeType: String? = null,
)

// 重编码后的图片载荷与目标尺寸。
data class EncodedImageBytes(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val mimeType: String = "image/jpeg",
)

// 跨平台媒体编解码端口：隔离 Android Bitmap/ExifInterface/MediaExtractor 与纯 JVM ImageIO，
// 供 core:network（ImageEncoder / ComfyProfileVerifier）与 core:tools（ReadImageTool）共用。
interface PlatformMediaCodec {
    fun probeImage(file: File): ImageBounds?

    fun encodeJpeg(
        file: File,
        maxEdge: Int,
        maxPixels: Long = Long.MAX_VALUE,
        quality: Int = 85,
        normalizeExif: Boolean = true,
    ): EncodedImageBytes?

    fun isVideoReadable(file: File): Boolean
}
