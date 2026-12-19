package com.mine.mio.feature.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.mine.mio.core.model.copyStreamBoundedToFile
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.sanitizeSingleFileName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val MAX_FONT_BYTES = 32L * 1024L * 1024L

// 字体文件复制 helper：有界拷进 filesDir/fonts，清洗 SAF 文件名防路径穿越，失败自动删残片返回 null
internal suspend fun copyFontToInternal(context: Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        try {
            val dir = File(context.filesDir, "fonts").apply { if (!exists()) mkdirs() }
            val safeName = sanitizeSingleFileName(fontDisplayName(context, uri), "font.ttf")
            val target = File(dir, "${System.currentTimeMillis()}_$safeName")
            context.contentResolver.openInputStream(uri)?.use { input ->
                copyStreamBoundedToFile(input, target, MAX_FONT_BYTES, "字体文件")
            } ?: return@withContext null
            target.absolutePath
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            MineLog.w("FontFileStore", "复制字体文件失败: uri=$uri", e)
            null
        }
    }

// 从 ContentResolver 取选中文件的原始显示名，取不到兜底 font.ttf
private fun fontDisplayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }