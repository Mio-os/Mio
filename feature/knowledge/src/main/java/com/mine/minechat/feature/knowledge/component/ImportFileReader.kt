package com.mine.minechat.feature.knowledge.component

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns

/**
 * SAF 导入文件读取（本页私有）：feature 层只读「名称 / mime / 字节」，
 * 文本抽取与 mime 宽容判定在 core:knowledge 的 DocParser（SAF 对 .md 常报
 * octet-stream，故解析侧不按 mime 拒收）。读取失败返回 null（静默跳过该文件）。
 */

/** SAF 读出的单个文件。 */
internal class ImportFile(val name: String, val mime: String, val bytes: ByteArray)

/** 文件选择器 mime 过滤：txt / md 及一切文本。 */
internal val importMimeTypes = arrayOf("text/plain", "text/markdown", "text/*")

/** 读取 SAF Uri 为 [ImportFile]（打开失败 / 无权限返回 null）。 */
internal fun Context.readImportFile(uri: Uri): ImportFile? = runCatching {
    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
    val name = queryDisplayName(uri) ?: uri.lastPathSegment ?: IMPORT_FALLBACK_NAME
    ImportFile(name = name, mime = contentResolver.getType(uri) ?: "text/plain", bytes = bytes)
}.getOrNull()

/** 显示名：OpenableColumns.DISPLAY_NAME（对齐 SAF 通用做法），查不到返回 null。 */
private fun Context.queryDisplayName(uri: Uri): String? =
    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }

private const val IMPORT_FALLBACK_NAME = "import.txt"
