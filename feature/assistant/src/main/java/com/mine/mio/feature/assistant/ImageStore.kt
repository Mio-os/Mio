package com.mine.mio.feature.assistant

import android.content.Context
import android.net.Uri
import com.mine.mio.core.model.copyStreamBoundedToFile
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val MAX_ASSISTANT_IMAGE_BYTES = 20L * 1024L * 1024L

// 相册图有界复制进应用私有目录（背景图 / 头像共用）；返回绝对路径，失败清理残片返回 null。
internal suspend fun copyImageToInternal(context: Context, uri: Uri, subdir: String, prefix: String): String? =
    withContext(Dispatchers.IO) {
        try {
            val dir = File(context.filesDir, subdir).apply { if (!exists()) mkdirs() }
            val ext = imageExtension(context, uri)
            val target = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                copyStreamBoundedToFile(input, target, MAX_ASSISTANT_IMAGE_BYTES, "助手图片")
            } ?: return@withContext null
            target.absolutePath
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            MineLog.w("AssistantImageStore", "复制助手图片失败: uri=$uri", e)
            null
        }
    }

private fun imageExtension(context: Context, uri: Uri): String = when (context.contentResolver.getType(uri)) {
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    else -> "jpg"
}