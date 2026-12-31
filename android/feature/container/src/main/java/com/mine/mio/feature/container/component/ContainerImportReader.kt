package com.mine.mio.feature.container.component

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.mine.mio.core.model.log.MineLog
import java.io.ByteArrayOutputStream
import java.io.InputStream

// SAF 导入文件读取：不限格式不解析内容，只读「名称 + 字节」交仓库落位。
// 失败/超限返回 null，各 null 出口留一行日志供排查。

private const val TAG = "ContainerImport"

// SAF 读出的单个文件。
internal class ContainerImportFile(val name: String, val bytes: ByteArray)

// 文件选择器 mime 过滤：任意类型。
internal val containerImportMimeTypes = arrayOf("*/*")

// 单文件导入上限（字节）：与 ContainerLimits.IMPORT_MAX_BYTES 对齐，改值须两处同步。
private const val IMPORT_MAX_BYTES = 20L * 1024 * 1024

private const val READ_CHUNK_BYTES = 64 * 1024

private const val IMPORT_FALLBACK_NAME = "import.bin"

// 读取 SAF Uri；打开失败/超限/异常返回 null 并留日志。
internal fun Context.readContainerImportFile(uri: Uri): ContainerImportFile? = runCatching {
    val stream = contentResolver.openInputStream(uri)
    if (stream == null) {
        MineLog.w(TAG, "导入读取失败：openInputStream 返回 null（无权限/源已失效），uri=$uri")
        return@runCatching null
    }
    val bytes = stream.use { it.readCappedBytes() }
    if (bytes == null) {
        MineLog.w(TAG, "导入读取失败：超单文件上限（${IMPORT_MAX_BYTES / 1024 / 1024}MB），uri=$uri")
        return@runCatching null
    }
    val name = queryContainerDisplayName(uri) ?: uri.lastPathSegment ?: IMPORT_FALLBACK_NAME
    ContainerImportFile(name = name, bytes = bytes)
}.onFailure {
    MineLog.w(TAG, "导入读取失败：读流异常，uri=$uri", it)
}.getOrNull()

// 分块读至上限：触顶判超限拒收，防大文件撑爆内存。
private fun InputStream.readCappedBytes(): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(READ_CHUNK_BYTES)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        total += read
        if (total > IMPORT_MAX_BYTES) return null
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

// 查显示名（OpenableColumns.DISPLAY_NAME），查不到返回 null。
private fun Context.queryContainerDisplayName(uri: Uri): String? =
    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }
