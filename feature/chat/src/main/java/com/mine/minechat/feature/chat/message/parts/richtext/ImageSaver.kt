package com.mine.minechat.feature.chat.message.parts.richtext

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.annotation.RequiresApi
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// 保存相册常量（私有，仅本文件使用）
private const val AlbumDir = "MineChat"          // Pictures/MineChat 子目录
private const val DefaultMime = "image/png"      // 扩展名不认识时兜底 MIME
private const val ConnectTimeoutMs = 15_000
private const val ReadTimeoutMs = 30_000
// MineLog 标签（吞失败返 false 的每一处都留一行）
private const val TAG = "ImageSaver"
// 日志里的源截断长度：data: 源是一整串 base64，落全量会淹没 logcat
private const val LogSrcMax = 120
// 很多图床/CDN 拒绝 Java 默认 UA（"Java/1.8…"），直连下载统一带浏览器 UA
private const val BrowserUserAgent =
    "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

/**
 * 下载图片并存入系统相册（Pictures/MineChat，MediaStore 索引，图库可见）。
 * 三种源：http(s) = HttpURLConnection 直下（浏览器 UA + 超时）；data: URI = base64 解码；
 * content:// / file: = resolver 读取。
 * API 29+ 走 IS_PENDING 两段式写入（免权限）；API 26–28 写公共目录 + DATA 列索引
 * （需 WRITE_EXTERNAL_STORAGE：manifest 已按 maxSdkVersion=28 声明，运行时授权由调用方处理）。
 * 任何异常（断网/404/防盗链/解码失败/插入失败）都吞掉返回 false，调用方只提示失败、绝不崩；
 * 每处吞掉的分支落一行 [MineLog.w]（阶段 + src 截断前缀），排障不再靠猜。
 */
internal suspend fun saveImageToGallery(context: Context, src: String): Boolean =
    withContext(Dispatchers.IO) {
        val srcHint = src.take(LogSrcMax)
        val bytes = runCatching { readImageBytes(context, src) }.getOrElse { error ->
            MineLog.w(TAG, "读取图片字节失败（阶段：下载/解码/解析源）：src=$srcHint", error)
            return@withContext false
        }
        val fileName = fileNameFor(src)
        val mime = mimeFor(fileName)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveViaMediaStoreQ(context, bytes, fileName, mime, srcHint)
            } else {
                saveViaPublicDir(context, bytes, fileName, mime, srcHint)
            }
        }.getOrElse { error ->
            MineLog.w(TAG, "写入相册失败（阶段：落盘/索引）：src=$srcHint", error)
            false
        }
    }

/** 按源类型取原始字节（保持原图不转码：png/webp/gif 动图原样落盘）。 */
private fun readImageBytes(context: Context, src: String): ByteArray = when {
    src.startsWith("data:") -> Base64.decode(src.substringAfter(",", ""), Base64.DEFAULT)
    src.startsWith("content://") || src.startsWith("file://") ->
        context.contentResolver.openInputStream(Uri.parse(src))?.use { it.readBytes() }
            ?: error("无法打开本地图片：$src")
    else -> {
        val conn = URL(src).openConnection() as HttpURLConnection
        try {
            conn.setRequestProperty("User-Agent", BrowserUserAgent)
            conn.connectTimeout = ConnectTimeoutMs
            conn.readTimeout = ReadTimeoutMs
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}

/** API 29+：MediaStore 两段式写入（IS_PENDING=1 写入 → 0 发布），免任何权限。 */
@RequiresApi(Build.VERSION_CODES.Q)
private fun saveViaMediaStoreQ(
    context: Context,
    bytes: ByteArray,
    fileName: String,
    mime: String,
    srcHint: String,
): Boolean {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Images.Media.MIME_TYPE, mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + AlbumDir)
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        values,
    )
    if (uri == null) {
        MineLog.w(TAG, "插入相册条目失败（阶段：MediaStore.insert）：src=$srcHint")
        return false
    }
    val out = resolver.openOutputStream(uri)
    if (out == null) {
        MineLog.w(TAG, "打开相册输出流失败（阶段：openOutputStream）：src=$srcHint")
        return false
    }
    out.use { it.write(bytes) }
    values.clear()
    values.put(MediaStore.Images.Media.IS_PENDING, 0)
    resolver.update(uri, values, null, null)
    return true
}

/** API 26–28：写 Pictures/MineChat 公共目录 + MediaStore DATA 列索引（旧系统唯一通路）。 */
@Suppress("DEPRECATION") // getExternalStoragePublicDirectory / DATA 列在 Q 弃用，但 26–28 必需
private fun saveViaPublicDir(
    context: Context,
    bytes: ByteArray,
    fileName: String,
    mime: String,
    srcHint: String,
): Boolean {
    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), AlbumDir)
    dir.mkdirs()
    val file = File(dir, fileName)
    file.writeBytes(bytes)
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DATA, file.absolutePath)
        put(MediaStore.Images.Media.MIME_TYPE, mime)
    }
    val inserted = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    if (inserted == null) {
        MineLog.w(TAG, "写入相册索引失败（阶段：MediaStore.insert·旧系统）：src=$srcHint")
        return false
    }
    return true
}

/**
 * 落盘文件名：http(s)/本地 = URL 末段清洗（非法字符→下划线、限 60 字符、无扩展名补 .png、
 * 空名回退时间戳）；data: URI 无路径可取 = minechat_时间戳.按声明 MIME 配扩展名。
 * 重名不冲突：Q+ MediaStore 自动加 (1) 后缀，旧系统同名覆盖属可接受行为。
 */
private fun fileNameFor(src: String): String {
    if (src.startsWith("data:")) {
        val declared = src.removePrefix("data:").substringBefore(';').substringBefore(',')
        return "minechat_${System.currentTimeMillis()}.${extForMime(declared)}"
    }
    val raw = src.substringBefore('?').substringBefore('#').substringAfterLast('/')
    val cleaned = raw.replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]"), "_").trim('_').take(60)
    val named = cleaned.ifBlank { "minechat_${System.currentTimeMillis()}" }
    return if ('.' in named) named else "$named.png"
}

/** 按扩展名猜 MIME（相册索引用；猜不出兜底 image/png，不影响字节内容）。 */
private fun mimeFor(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "bmp" -> "image/bmp"
    else -> DefaultMime
}

/** data: URI 声明的 MIME → 扩展名。 */
private fun extForMime(mime: String): String = when (mime) {
    "image/jpeg" -> "jpg"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "image/bmp" -> "bmp"
    else -> "png"
}
