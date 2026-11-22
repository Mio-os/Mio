package com.mine.minechat.feature.knowledge.component

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns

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

// 读取 SAF Uri 为 ImportFile；打开失败 / 无权限返回 null
internal fun Context.readImportFile(uri: Uri): ImportFile? = runCatching {
    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
    val name = queryDisplayName(uri) ?: uri.lastPathSegment ?: IMPORT_FALLBACK_NAME
    ImportFile(name = name, mime = contentResolver.getType(uri) ?: "text/plain", bytes = bytes)
}.getOrNull()

// 查 DISPLAY_NAME 显示名，查不到返回 null
private fun Context.queryDisplayName(uri: Uri): String? =
    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }

private const val IMPORT_FALLBACK_NAME = "import.txt"
