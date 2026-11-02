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

/**
 * 附件落盘 helper（P9-2 单段式，2026-11-02 对齐 rikkahub / Google 官方口径）。
 *
 *  - **选择即落真相目录** `filesDir/upload/`——没有暂存段、没有发送时的转正步骤；
 *    任何发送路径（UI / ADB / 程序化）拿到的都是真路径，发送链路零特判。
 *  - 必须选完即读（不变）：图库走 `ACTION_GET_CONTENT`，授权临时且不可持久化
 *    （`takePersistableUriPermission` 只对 `ACTION_OPEN_DOCUMENT` 有效），
 *    「只留 URI 在内存、发送时才读」会在「选完放一会儿再发」时直接读失败。
 *  - 相机例外：`TakePicture` 本来就往我们指定的路径写文件，[newCameraFile] 直接生进 upload，
 *    连复制都省了。
 *  - **移除即删**：文件名每次挑选都带毫秒 + 盐天然唯一（不同 chip / 消息不可能共享同一文件），
 *    故 [discardPending] 删除时不需要交叉引用检查；守卫只认 upload 目录（双保险）。
 *  - **孤儿**（选完没发就退走 / 进程死亡）：upload 里无 `message_part.content` 引用且过龄 →
 *    [AttachmentRepository.sweepOrphans] 差集清扫兜底（启动 + 删消息/会话/助手时触发）。
 *    Google 官方口径：cache 是一次性的（系统空间紧张随时清、读前要检查存在性）——
 *    待发附件是用户输入的草稿内容，不该住在这种目录里，故暂存段整体退役。
 */

/** 批量导入选择器返回的 content:// URI（图库 / 文件共用同一套 copy + mime 甄别），落进真相目录。 */
internal suspend fun importContentUris(context: Context, uris: List<Uri>): List<ChatMessagePart> =
    uris.mapNotNull { importContentUri(context, it) }

/**
 * 超长粘贴 → 文件附件：与「选文件」同族产物（upload 里一个 `.txt` + Document part），
 * 后续清扫 / 发送链路零特判。写盘失败返回 null（调用方给可读回音，不静默丢文本）。
 */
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

/** 相机待拍文件：系统相机往这里写，拍成即是真相文件（[TakePicture] 的落点，无需再复制）。 */
internal fun newCameraFile(context: Context): File =
    File(uploadDir(context), "camera_${System.currentTimeMillis()}.jpg")

/** 拍照回调：待拍文件校验通过即成为附件；空文件（用户取消/拍摄失败）返回 null，由调用方丢弃。 */
internal suspend fun cameraPart(file: File): ChatMessagePart? = withContext(Dispatchers.IO) {
    if (!file.isFile || file.length() <= 0L) null else ChatMessagePart.Image(Uri.fromFile(file).toString())
}

/**
 * 移除附件（长按删 chip / 拍完照又取消 / 超长粘贴又删掉）：**只删真相目录里的文件**。
 *
 * 安全性：文件名每次挑选都带毫秒 + 盐，天然唯一——chip 里这个文件不可能被其他 chip 或
 * 已落库消息共享；守卫只认 upload 目录（双保险，防路径拼错误删用户数据）。
 */
internal suspend fun discardPending(context: Context, parts: List<ChatMessagePart>): Unit =
    withContext(Dispatchers.IO) {
        val upload = uploadDir(context)
        parts.forEach { part ->
            val path = part.fileUrlOrNull()?.let { AttachmentPaths.localPathOf(it) } ?: return@forEach
            val file = File(path)
            if (file.parentFile == upload) runCatching { file.delete() }
        }
    }

/** 丢弃单个真相文件（相机取消 / 拍摄失败：文件可能已被写出来，但没人要它）。 */
internal suspend fun discardPendingFile(context: Context, file: File) {
    discardPending(context, listOf(ChatMessagePart.Image(Uri.fromFile(file).toString())))
}

/** 真相目录（[AttachmentRepository.UploadDirName] 是目录名的唯一出处）。 */
private fun uploadDir(context: Context): File =
    File(context.filesDir, AttachmentRepository.UploadDirName).apply { if (!exists()) mkdirs() }

private fun copyIntoUpload(context: Context, uri: Uri, mime: String, fileName: String): File? {
    val target = File(uploadDir(context), newName(mime, fileName, uri.hashCode()))
    context.contentResolver.openInputStream(uri)?.use { input ->
        target.outputStream().use { output -> input.copyTo(output) }
    } ?: return null
    return target
}

/** mime 甄别：`image/` 开头 → Image，其余 → Document（含从「文件」选择器里选到图的情况）。 */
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

/** 附件（图片/文件）承载的本地 url；文本/思考/工具分片没有文件，返回 null。 */
private fun ChatMessagePart.fileUrlOrNull(): String? = when (this) {
    is ChatMessagePart.Image -> url
    is ChatMessagePart.Document -> url
    else -> null
}
