package com.mine.minechat.feature.chat.attachments

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// 附件落盘 helper：选择即落真相目录 filesDir/upload/（单段式，无暂存转正），移除即删，孤儿由 sweepOrphans 清扫兜底

// 批量导入选择器返回的 content:// URI（图库 / 文件共用同一套 copy + mime 甄别），落进真相目录
internal suspend fun importContentUris(context: Context, uris: List<Uri>): List<ChatMessagePart> =
    uris.mapNotNull { importContentUri(context, it) }

// 超长粘贴 → 文件附件（upload 里一个 .txt + Document part）；写盘失败返回 null，由调用方给可读回音
internal suspend fun savePastedText(context: Context, text: String): ChatMessagePart.Document? =
    withContext(Dispatchers.IO) {
        runCatching {
            val fileName = "pasted_${System.currentTimeMillis()}.txt"
            val target = File(uploadDir(context), fileName)
            target.writeText(text, Charsets.UTF_8)
            ChatMessagePart.Document(Uri.fromFile(target).toString(), fileName)
        }.getOrNull()
    }

internal suspend fun importContentUri(context: Context, uri: Uri): ChatMessagePart? =
    withContext(Dispatchers.IO) {
        runCatching {
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            val fileName = queryDisplayName(context, uri) ?: "file"
            val target = copyIntoUpload(context, uri, mime, fileName) ?: return@runCatching null
            partOf(mime, target, fileName)
        }.getOrNull()
    }

// 相机待拍文件：系统相机往这里写，拍成即是真相文件，无需再复制
internal fun newCameraFile(context: Context): File =
    File(uploadDir(context), "camera_${System.currentTimeMillis()}.jpg")

// 拍照回调：待拍文件校验通过即成为附件；空文件（取消/失败）返回 null 由调用方丢弃
internal suspend fun cameraPart(file: File): ChatMessagePart? = withContext(Dispatchers.IO) {
    if (!file.isFile || file.length() <= 0L) null else ChatMessagePart.Image(Uri.fromFile(file).toString())
}

// 移除附件（长按删 chip / 拍完又取消）：只删真相目录里的文件（守卫只认 upload 目录）
internal suspend fun discardPending(context: Context, parts: List<ChatMessagePart>): Unit =
    withContext(Dispatchers.IO) {
        val upload = uploadDir(context)
        parts.forEach { part ->
            val path = part.fileUrlOrNull()?.let { AttachmentPaths.localPathOf(it) } ?: return@forEach
            val file = File(path)
            if (file.parentFile == upload) runCatching { file.delete() }
        }
    }

// 丢弃单个真相文件（相机取消 / 拍摄失败）
internal suspend fun discardPendingFile(context: Context, file: File) {
    discardPending(context, listOf(ChatMessagePart.Image(Uri.fromFile(file).toString())))
}

// 真相目录（AttachmentRepository.UploadDirName 是目录名的唯一出处）
private fun uploadDir(context: Context): File =
    File(context.filesDir, AttachmentRepository.UploadDirName).apply { if (!exists()) mkdirs() }

private fun copyIntoUpload(context: Context, uri: Uri, mime: String, fileName: String): File? {
    val target = File(uploadDir(context), newName(mime, fileName, uri.hashCode()))
    context.contentResolver.openInputStream(uri)?.use { input ->
        target.outputStream().use { output -> input.copyTo(output) }
    } ?: return null
    return target
}

// mime 甄别：image/ 开头 → Image，其余 → Document
private fun partOf(mime: String, target: File, fileName: String): ChatMessagePart {
    val url = Uri.fromFile(target).toString()
    return if (mime.startsWith("image/")) ChatMessagePart.Image(url)
    else ChatMessagePart.Document(url, fileName)
}

private fun newName(mime: String, fileName: String, salt: Int): String =
    "upload_${System.currentTimeMillis()}_${salt}.${extensionFor(mime, fileName)}"

private fun queryDisplayName(context: Context, uri: Uri): String? {
    var name: String? = null
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) name = cursor.getString(idx)
        }
    }
    return name
}

private fun extensionFor(mime: String, fileName: String): String {
    val fromName = fileName.substringAfterLast('.', "").takeIf { it.isNotBlank() && it.length <= 5 }
    if (!fromName.isNullOrBlank()) return fromName.lowercase()
    return when (mime) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "application/pdf" -> "pdf"
        else -> "bin"
    }
}

// 附件（图片/文件）承载的本地 url；文本/思考/工具分片返回 null
private fun ChatMessagePart.fileUrlOrNull(): String? = when (this) {
    is ChatMessagePart.Image -> url
    is ChatMessagePart.Document -> url
    else -> null
}
