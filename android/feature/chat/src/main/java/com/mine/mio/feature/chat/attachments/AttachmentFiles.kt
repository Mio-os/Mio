package com.mine.mio.feature.chat.attachments

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.sanitizeSingleFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

private const val MAX_CHAT_ATTACHMENT_BYTES = 100L * 1024 * 1024

// 待发图片单独暂存。写入用户消息时图库登记原件并将暂存引用转为图库引用。

// 批量导入选择器返回的 content:// URI（图库 / 文件共用同一套 copy + mime 甄别），落进真相目录
internal suspend fun importContentUris(
    context: Context,
    uris: List<Uri>,
    attachmentRepo: AttachmentRepository? = null,
    nodeId: String = "local",
): List<ChatMessagePart> =
    uris.mapNotNull { importContentUri(context, it, attachmentRepo, nodeId) }

// 超长粘贴 → 文件附件（经当前节点 AttachmentRepository 流式落盘，本机落 upload/，云端自动上传至服务端）
internal suspend fun savePastedText(
    context: Context,
    text: String,
    attachmentRepo: AttachmentRepository? = null,
    nodeId: String = "local",
): ChatMessagePart.Document? =
    withContext(Dispatchers.IO) {
        runSuspendCatching {
            val fileName = "pasted_${System.currentTimeMillis()}.txt"
            val stored = attachmentRepo?.storeDocument(fileName, text.byteInputStream(Charsets.UTF_8))
            if (stored != null) {
                ChatMessagePart.Document(stored.url, fileName)
            } else {
                val target = File(uploadDir(context), fileName)
                target.writeText(text, Charsets.UTF_8)
                ChatMessagePart.Document(Uri.fromFile(target).toString(), fileName).also {
                    warmAttachmentMetadata(it, nodeId)
                }
            }
        }.onFailure { MineLog.w("AttachmentFiles", "保存超长粘贴文本失败", it) }.getOrNull()
    }

internal suspend fun importContentUri(
    context: Context,
    uri: Uri,
    attachmentRepo: AttachmentRepository? = null,
    nodeId: String = "local",
): ChatMessagePart? =
    withContext(Dispatchers.IO) {
        runSuspendCatching {
            ensureActive()
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            val fileName = queryDisplayName(context, uri) ?: "file"
            val target = copyIntoUpload(context, uri, mime, fileName) ?: return@runSuspendCatching null
            val part = partOf(target, fileName)
            if (part is ChatMessagePart.Document) {
                val stored = attachmentRepo?.let { r -> target.inputStream().use { input -> r.storeDocument(fileName, input) } }
                if (stored != null) {
                    val storedLocal = AttachmentPaths.localPathOf(stored.url)
                    if (storedLocal != target.absolutePath) runCatching { target.delete() }
                    return@runSuspendCatching ChatMessagePart.Document(stored.url, fileName)
                }
            }
            part.also { warmAttachmentMetadata(it, nodeId) }
        }.onFailure { MineLog.w("AttachmentFiles", "导入聊天附件失败：$uri", it) }.getOrNull()
    }

// 相机待拍文件：系统相机往这里写，拍成即是真相文件，无需再复制
internal fun newCameraFile(context: Context): File =
    File(imageDraftDir(context), "camera_${java.util.UUID.randomUUID()}.jpg")

// 拍照回调：待拍文件校验通过即成为附件；空文件（取消/失败）返回 null 由调用方丢弃
internal suspend fun cameraPart(file: File, nodeId: String = "local"): ChatMessagePart? = withContext(Dispatchers.IO) {
    if (!file.isFile || file.length() <= 0L) null
    else ChatMessagePart.Image(Uri.fromFile(file).toString()).also { warmAttachmentMetadata(it, nodeId) }
}

// 移除附件（长按删 chip / 拍完又取消）：只删真相目录里的文件（守卫只认 upload 目录）
internal suspend fun discardPending(context: Context, parts: List<ChatMessagePart>): Unit =
    withContext(Dispatchers.IO) {
        val upload = uploadDir(context)
        parts.forEach { part ->
            val path = part.fileUrlOrNull()?.let { AttachmentPaths.localPathOf(it) } ?: return@forEach
            val file = File(path)
            if (file.parentFile == imageDraftDir(context) ||
                part is ChatMessagePart.Document && file.parentFile == upload
            ) runCatching { file.delete() }
        }
    }

// 丢弃单个真相文件（相机取消 / 拍摄失败）
internal suspend fun discardPendingFile(context: Context, file: File) {
    discardPending(context, listOf(ChatMessagePart.Image(Uri.fromFile(file).toString())))
}

// 真相目录（AttachmentRepository.UploadDirName 是目录名的唯一出处）
private fun uploadDir(context: Context): File =
    File(context.filesDir, AttachmentRepository.UploadDirName).apply { if (!exists()) mkdirs() }

// 拷贝即哈希（DigestOutputStream 同一遍 IO 顺手算 SHA-256，零额外读盘）：先落 .tmp_ 暂存，
// 算完换内容寻址名 upload_<sha256前16>.<ext>——同内容重导入 = 同名命中 → 删暂存复用既有文件
// （零重复磁盘 + 派生缓存键天然一致）；renameTo 失败且目标在场也按复用收口（竞态兜底）。
private fun imageDraftDir(context: Context): File =
    File(uploadDir(context), AttachmentRepository.ImageDraftDirName).apply { mkdirs() }

private fun copyIntoUpload(context: Context, uri: Uri, mime: String, fileName: String): File? {
    val ext = extensionFor(mime, fileName)
    val dir = uploadDir(context)
    val temp = File(dir, ".tmp_${System.currentTimeMillis()}_${uri.hashCode()}.$ext")
    val sha = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            temp.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > MAX_CHAT_ATTACHMENT_BYTES) {
                        throw IOException("附件超过 ${MAX_CHAT_ATTACHMENT_BYTES / (1024 * 1024)} MB 上限")
                    }
                    md.update(buf, 0, read)
                    output.write(buf, 0, read)
                }
            }
            md.digest()
        } ?: run { temp.delete(); return null }
    } catch (t: Throwable) {
        temp.delete()
        throw t
    }
    if (FileClassifier.classify(temp).kind == FileKind.Image) {
        val name = sanitizeSingleFileName(fileName, fallback = "图片.$ext").take(120)
        val draft = File(imageDraftDir(context), "${java.util.UUID.randomUUID()}_$name")
        if (temp.renameTo(draft)) return draft
        temp.delete()
        return null
    }
    val final = File(dir, "upload_${sha.toHex16()}.$ext")
    if (final.exists()) {
        temp.delete()
        return final
    }
    if (temp.renameTo(final)) return final
    if (final.exists()) {
        temp.delete()
        return final
    }
    temp.delete()
    return null
}

private fun ByteArray.toHex16(): String =
    joinToString("") { "%02x".format(it.toInt() and 0xFF) }.take(16)

// 归一化甄别（2026-11-13）：魔数+扩展名分类说了算——provider mime 不可靠（SAF 常给
// application/octet-stream，也会把视频错标 image/*）。Image 型才进 vision 通道，
// 其余归 Document（Video/Audio/… 由 prompt 面归一化器降占位符，不再全量 readText）。
private fun partOf(target: File, fileName: String): ChatMessagePart {
    val url = Uri.fromFile(target).toString()
    return if (FileClassifier.classify(target).kind == FileKind.Image) ChatMessagePart.Image(url)
    else ChatMessagePart.Document(url, fileName)
}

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

internal fun extensionFor(mime: String, fileName: String): String {
    val raw = fileName.substringAfterLast('.', "").lowercase()
    if (raw.length in 1..6 && raw.all { it in 'a'..'z' || it in '0'..'9' }) return raw
    return when (mime) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "application/pdf" -> "pdf"
        else -> "bin"
    }
}

// 附件（图片/文件）承载的本地 url 与本地路径解析移住 InAppFiles.kt（internal，供引用守卫共用）。

