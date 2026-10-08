package com.mine.minechat.feature.workenv.component

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.mine.minechat.core.model.log.MineLog
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * SAF 导入文件读取（工作区版，本页私有）：工作区是通用文件区，不限格式、不解析内容、
 * 不看 mime——只读「名称 + 字节」转交仓库落位。与知识库版（文本类过滤 + mime 透传）
 * 契约不同，不触发两次法则。读取失败/超限返回 null（调用方计入失败数）；
 * 三条 null 出口各落一行 [MineLog.w]（打开失败 / 超限 / 读异常）——上层只报「失败 N 个」，
 * 不落日志就分不清是权限、超限还是流断了。
 */

private const val TAG = "WorkEnvImport"

/** SAF 读出的单个文件。 */
internal class WorkEnvImportFile(val name: String, val bytes: ByteArray)

/** 文件选择器 mime 过滤：任意类型。 */
internal val workEnvImportMimeTypes = arrayOf("*/*")

/**
 * 单文件导入上限（字节）：与 WorkEnvLimits.IMPORT_MAX_BYTES 对齐——feature 不能依赖
 * core:workenv，改值须两处同步（方案 D12）。读到上限 +1 即判超限，不吃满内存。
 */
private const val IMPORT_MAX_BYTES = 20L * 1024 * 1024

private const val READ_CHUNK_BYTES = 64 * 1024

private const val IMPORT_FALLBACK_NAME = "import.bin"

/** 读取 SAF Uri 为 [WorkEnvImportFile]（打开失败 / 无权限 / 超 20MB 返回 null，各留一行日志）。 */
internal fun Context.readWorkEnvImportFile(uri: Uri): WorkEnvImportFile? = runCatching {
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
    val name = queryWorkEnvDisplayName(uri) ?: uri.lastPathSegment ?: IMPORT_FALLBACK_NAME
    WorkEnvImportFile(name = name, bytes = bytes)
}.onFailure {
    MineLog.w(TAG, "导入读取失败：读流异常，uri=$uri", it)
}.getOrNull()

/** 分块读至上限 +1 字节：触顶即判超限拒收（null），避免大文件撑爆内存。 */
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

/** 显示名：OpenableColumns.DISPLAY_NAME（对齐知识库 SAF 读取器做法），查不到返回 null。 */
private fun Context.queryWorkEnvDisplayName(uri: Uri): String? =
    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }
