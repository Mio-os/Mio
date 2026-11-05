package com.mine.minechat.feature.userprofile

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// 把相册选中的头像复制到私有目录，返回绝对路径；失败返回 null。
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
