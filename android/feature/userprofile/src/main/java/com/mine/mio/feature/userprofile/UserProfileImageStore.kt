package com.mine.mio.feature.userprofile

import android.content.Context
import android.net.Uri
import com.mine.mio.core.model.copyStreamBoundedToFile
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val MAX_PROFILE_IMAGE_BYTES = 20L * 1024L * 1024L

// 把相册选中的头像有界复制到私有目录，返回绝对路径；失败自动清理残片并返回 null。
internal suspend fun copyImageToProfileInternal(context: Context, uri: Uri, subdir: String, prefix: String): String? =
    withContext(Dispatchers.IO) {
        try {
            val dir = File(context.filesDir, subdir).apply { if (!exists()) mkdirs() }
            val ext = imageExtension(context, uri)
            val target = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                copyStreamBoundedToFile(input, target, MAX_PROFILE_IMAGE_BYTES, "头像图片")
            } ?: return@withContext null
            target.absolutePath
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            MineLog.w("UserProfileImageStore", "复制头像失败: uri=$uri", e)
            null
        }
    }

private fun imageExtension(context: Context, uri: Uri): String = when (context.contentResolver.getType(uri)) {
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    else -> "jpg"
}
