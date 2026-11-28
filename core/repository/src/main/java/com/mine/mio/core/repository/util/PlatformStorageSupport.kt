package com.mine.mio.core.repository.util

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Locale

// 纯 JVM 原子文件读写（兼容旧 Android AtomicFile 留下的 .bak 文件）。
internal object AtomicFileIo {
    fun readTextOrNull(file: File): String? {
        val backup = File("${file.path}.bak")
        val source = when {
            backup.isFile -> {
                file.delete()
                backup.renameTo(file)
                file
            }
            file.isFile -> file
            else -> return null
        }
        return source.readText(Charsets.UTF_8)
    }

    fun writeText(file: File, value: String) {
        val parent = file.parentFile
        if (parent != null) check(parent.isDirectory || parent.mkdirs() || parent.isDirectory)
        val tmp = File(file.parentFile, "${file.name}.new")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(value.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), file.toPath(), REPLACE_EXISTING)
            }
            File("${file.path}.bak").delete()
        } finally {
            tmp.delete()
        }
    }
}

// 线程安全 LRU 缓存（替代 android.util.LruCache）。
internal class SynchronizedLruCache<K : Any, V : Any>(private val maxSize: Int) {
    private val map = object : LinkedHashMap<K, V>(maxSize.coerceAtMost(64), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = size > maxSize
    }

    @Synchronized
    fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V): V? = map.put(key, value)
}

// content:// 读取端口：Android 由 core:repository-android 注入 ContentResolver 实现；JVM 默认返回 null。
fun interface MediaContentReader {
    fun open(uri: String): InputStream?
}

val NoOpMediaContentReader = MediaContentReader { null }

// 图像尺寸与方向探测结果（宽/高为存储像素，swappedOrientation 表示需旋转 90°/270°）。
data class ProbedImageBounds(
    val width: Int,
    val height: Int,
    val mime: String?,
    val swappedOrientation: Boolean = false,
)

// 扩展图像格式探测端口（HEIC/AVIF 等非内置头格式由 Android 侧 BitmapFactory+ExifInterface 补充）。
fun interface ImageBoundsDecoder {
    fun decode(file: File): ProbedImageBounds?
}

val NoOpImageBoundsDecoder = ImageBoundsDecoder { null }

internal fun mimeToImageExtension(mime: String?): String? = when (mime?.lowercase(Locale.ROOT)) {
    "image/jpeg", "image/jpg" -> "jpg"
    "image/png" -> "png"
    "image/gif" -> "gif"
    "image/webp" -> "webp"
    "image/bmp", "image/x-ms-bmp" -> "bmp"
    "image/heic" -> "heic"
    "image/heif" -> "heif"
    "image/avif" -> "avif"
    "image/svg+xml" -> "svg"
    "image/tiff" -> "tiff"
    "image/x-icon", "image/vnd.microsoft.icon" -> "ico"
    else -> null
}

// 统一生成 file:// URI（Windows / Linux / Android 一致，兼容 AttachmentPaths.localPathOf）。
internal fun fileUriString(file: File): String = "file://${file.toURI().rawPath}"
