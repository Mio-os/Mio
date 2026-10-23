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
 * 附件落盘 helper（2026-09-26 性能债务 #7 改为**两段式**；目录名契约在 [AttachmentRepository] 的伴生对象）。
 *
 *  - **待发段** `cacheDir/pending/`：素材一选完立刻复制进来。必须**选完即读**——图库走
 *    `ACTION_GET_CONTENT`，授权是临时的且**不可持久化**（`takePersistableUriPermission` 只对
 *    `ACTION_OPEN_DOCUMENT` 有效），「只留 URI 在内存、发送时才读」会在「选完放一会儿再发」时直接读失败。
 *    相机例外：`TakePicture` 本来就往我们自己的 cacheDir 写文件，[newCameraFile] 直接把它生进 pending，
 *    连复制都省了。
 *  - **已发段** `filesDir/upload/`：点发送、消息真要落库之前由 [promoteToUpload] 用 `renameTo` 原地改名
 *    （同一分区 ⇒ 原子、零拷贝、此后不再依赖任何授权）。
 *
 * 关键收益：**没发出去的文件永远停在待发段**（长按删掉 / 切会话 / 进程被杀），由
 * [AttachmentRepository.clearPending] 整目录无条件清扫——待发段不跨进程，进去就是垃圾，不必给每条漏
 * 路径打补丁；只有已发段被 `message_part.content` 以 `file://` 引用，才需要按引用差集清扫。
 * 附带一条：**待发文件天然不共享**（每次挑选都落新文件名：毫秒 + 盐），故 [discardPending] 不需要做
 * 「别的 chip 是否还引用它」的交叉检查——这也是两段式砍掉的一个分支。
 */

/** 批量导入选择器返回的 content:// URI（图库 / 文件共用同一套 copy + mime 甄别），落到待发目录。 */
internal suspend fun importContentUris(context: Context, uris: List<Uri>): List<ChatMessagePart> =
    uris.mapNotNull { importContentUri(context, it) }

/**
 * 超长粘贴 → 待发文件附件（2026-10-23）：与「选文件」同族产物（`pending/` 里一个 `.txt` + Document part），
 * 于是后续 promote / 清扫 / 发送链路**零特判**。写盘失败返回 null（调用方给可读回音，不静默丢文本）。
 */
internal suspend fun savePastedText(context: Context, text: String): ChatMessagePart.Document? =
    withContext(Dispatchers.IO) {
        runCatching {
            val fileName = "pasted_${System.currentTimeMillis()}.txt"
            val target = File(pendingDir(context), fileName)
            target.writeText(text, Charsets.UTF_8)
            ChatMessagePart.Document(Uri.fromFile(target).toString(), fileName)
        }.getOrNull()
    }

internal suspend fun importContentUri(context: Context, uri: Uri): ChatMessagePart? =
    withContext(Dispatchers.IO) {
        runCatching {
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            val fileName = queryDisplayName(context, uri) ?: "file"
            val target = copyIntoPending(context, uri, mime, fileName) ?: return@runCatching null
            partOf(mime, target, fileName)
        }.getOrNull()
    }

/** 相机待拍文件：系统相机往这里写，拍成即是待发文件（[TakePicture] 的落点，无需再复制）。 */
internal fun newCameraFile(context: Context): File =
    File(pendingDir(context), "camera_${System.currentTimeMillis()}.jpg")

/** 拍照回调：待拍文件校验通过即成为附件；空文件（用户取消/拍摄失败）返回 null，由调用方丢弃。 */
internal suspend fun cameraPart(file: File): ChatMessagePart? = withContext(Dispatchers.IO) {
    if (!file.isFile || file.length() <= 0L) null else ChatMessagePart.Image(Uri.fromFile(file).toString())
}

/**
 * 发送落库**前**把待发文件改名进已发目录，返回改写 url 后的 parts（调用方须用返回值落库与上屏）。
 *
 * ⚠ `renameTo` 保留原 mtime（= 挑选那一刻，可能已过去几十分钟），会让差集清扫的年龄闸门失效（刚改完就被
 * 当成年迈孤儿），故改完显式刷新 mtime。
 * ⚠ 单个文件失败（跨分区 / 目标同名删不掉）先退回复制，复制也失败则**原样返回该 part**——宁可留一个显示
 * 不出来的图标，也不让整条发送失败（提示词侧另走「文件读不到」的既有降级）。
 */
internal suspend fun promoteToUpload(context: Context, parts: List<ChatMessagePart>): List<ChatMessagePart> =
    withContext(Dispatchers.IO) {
        parts.map { part ->
            val url = part.fileUrlOrNull() ?: return@map part
            // ⚠ 必须经 localPathOf **解码**（落库 url 是 Uri.fromFile 的百分号转义形态，扩展名可为中文/带空格）：
            // 裸剥前缀会把这些文件误判成「读不到」⇒ part 原样停留在待发区 ⇒ 下次启动 clearPending
            // 整目录盲删 ⇒ 消息引用的附件真丢（2026-09-26 #18，同 fileSize 一批修复）
            val path = AttachmentPaths.localPathOf(url) ?: return@map part
            val target = promoteOne(context, File(path)) ?: return@map part
            part.withFileUrl(Uri.fromFile(target).toString())
        }
    }

/** 丢弃待发附件（长按移除 / 拍完照又取消）：**只删待发目录里的文件**，已发目录一律不碰。 */
internal suspend fun discardPending(context: Context, parts: List<ChatMessagePart>): Unit =
    withContext(Dispatchers.IO) {
        val pending = pendingDir(context)
        parts.forEach { part ->
            val path = part.fileUrlOrNull()?.let { AttachmentPaths.localPathOf(it) } ?: return@forEach
            val file = File(path)
            // 双保险：只认待发目录下的文件（已发目录里的文件可能有消息行引用，删掉就是丢用户数据）
            if (file.parentFile == pending) runCatching { file.delete() }
        }
    }

/** 丢弃单个待发文件（相机取消 / 拍摄失败：文件可能已被写出来，但没人要它）。 */
internal suspend fun discardPendingFile(context: Context, file: File) {
    discardPending(context, listOf(ChatMessagePart.Image(Uri.fromFile(file).toString())))
}

/** 改名进已发目录；不足则退回复制；再失败返回 null（调用方保留原 part）。 */
private fun promoteOne(context: Context, src: File): File? {
    if (!src.isFile) return null
    val target = File(uploadDir(context), src.name)
    if (src.absolutePath == target.absolutePath) return target
    val renamed = runCatching {
        // 同名冲突理论上不存在（名字带毫秒 + 盐），防御性清掉再改名
        if (target.exists()) target.delete()
        src.renameTo(target)
    }.getOrDefault(false)
    if (!renamed) {
        runCatching {
            src.copyTo(target, overwrite = true)
            src.delete()
        }.getOrElse { return null }
    }
    target.setLastModified(System.currentTimeMillis())
    return target
}

/** 已发目录里的文件（不落盘，只算路径；[AttachmentRepository.UploadDirName] 是目录名的唯一出处）。 */
private fun uploadDir(context: Context): File = File(context.filesDir, AttachmentRepository.UploadDirName)

/** 待发目录（cacheDir 下；cacheDir 由系统在空间紧张时回收，正是待发文件该有的待遇）。 */
private fun pendingDir(context: Context): File =
    File(context.cacheDir, AttachmentRepository.PendingDirName).apply { if (!exists()) mkdirs() }

private fun copyIntoPending(context: Context, uri: Uri, mime: String, fileName: String): File? {
    val target = File(pendingDir(context), newName(mime, fileName, uri.hashCode()))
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

private fun ChatMessagePart.withFileUrl(newUrl: String): ChatMessagePart = when (this) {
    is ChatMessagePart.Image -> copy(url = newUrl)
    is ChatMessagePart.Document -> copy(url = newUrl)
    else -> this
}