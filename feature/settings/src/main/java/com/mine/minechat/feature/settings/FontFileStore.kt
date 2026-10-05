package com.mine.minechat.feature.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 字体文件（.ttf/.otf）复制到应用私有目录的 helper。
 * 复制到 filesDir/fonts/<timestamp>_<原文件名>，返回绝对路径；失败返回 null。
 */
internal suspend fun copyFontToInternal(context: Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "fonts").apply { if (!exists()) mkdirs() }
            val target = File(dir, "${System.currentTimeMillis()}_${fontDisplayName(context, uri)}")
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return@runCatching null
            target.absolutePath
        }.getOrNull()
    }

/** 从 ContentResolver 取选中文件的原始显示名（最后一段，防路径分隔符），取不到兜底 font.ttf。 */
private fun fontDisplayName(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "font.ttf"