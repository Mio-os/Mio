package com.mine.minechat.feature.userprofile

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 用户头像相册选图复制到应用私有目录的 helper（逻辑同 assistant/ImageStore）。
 * 原为 chat 侧 ChatImageStore（唯一消费者 = 抽屉 UserBar），随头像编辑职能迁至本模块。
 * 复制到 filesDir/<subdir>/<prefix>_<timestamp>.<ext>，返回绝对路径；失败返回 null。
 */
internal suspend fun copyImageToProfileInternal(context: Context, uri: Uri, subdir: String, prefix: String): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, subdir).apply { if (!exists()) mkdirs() }
            val ext = imageExtension(context, uri)
            val target = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return@runCatching null
            target.absolutePath
        }.getOrNull()
    }

private fun imageExtension(context: Context, uri: Uri): String = when (context.contentResolver.getType(uri)) {
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    else -> "jpg"
}
