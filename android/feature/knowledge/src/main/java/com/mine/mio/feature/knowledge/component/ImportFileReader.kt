package com.mine.mio.feature.knowledge.component

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.mine.mio.core.model.readStreamBounded

// SAF 导入文件读取（本页私有）：feature 层只读名称/mime/字节，解析在 core:knowledge；读取失败返回 null

// SAF 读出的单个文件
internal class ImportFile(val name: String, val mime: String, val bytes: ByteArray)

// 文件选择器 mime 过滤：txt / md / docx 及一切文本
internal val importMimeTypes = arrayOf(
    "text/plain",
    "text/markdown",
    "text/*",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
)

// 读取 SAF Uri 为 ImportFile（20 MiB 有界流式读取防 OOM；失败向上抛可读异常供 UI 提示）
internal fun Context.readImportFile(uri: Uri): ImportFile {
    val bytes = contentResolver.openInputStream(uri)?.use {
        readStreamBounded(it, MAX_IMPORT_DOC_BYTES, "文档")
    } ?: error("无法读取所选文件")
    val name = queryDisplayName(uri) ?: uri.lastPathSegment ?: IMPORT_FALLBACK_NAME
    return ImportFile(name = name, mime = contentResolver.getType(uri) ?: "text/plain", bytes = bytes)
}

// 查 DISPLAY_NAME 显示名，查不到返回 null
private fun Context.queryDisplayName(uri: Uri): String? =
    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }

private const val IMPORT_FALLBACK_NAME = "import.txt"
private const val MAX_IMPORT_DOC_BYTES = 20 * 1024 * 1024
