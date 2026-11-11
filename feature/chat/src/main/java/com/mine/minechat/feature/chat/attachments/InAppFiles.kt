package com.mine.minechat.feature.chat.attachments

import android.content.Context
import android.net.Uri
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// 应用内附件库（胶囊第 4 项「应用内」的数据面）：扫描 upload 真相目录，图片/文件两类，
// 按修改时间倒序。复用 = 直接引用原路径建 part（零拷贝，多消息共享同一文件）。
// 与去重/清理级联（附件复用 P2，待拍板）正交：本文件只管「列出来 + 变成待发 part」。

// 一个可复用的应用内文件：part 即选取产物（Image/Document，url 复用原文件），name 供 UI 展示，
// path = 本地绝对路径（缩略图解码用，绕开落库 url 的百分号转义形态）。
internal data class InAppFile(
    val part: ChatMessagePart,
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val isImage: Boolean,
)

// 扫描真相目录（filesDir/upload/）：只收非空常规文件；空目录回空表。
internal suspend fun listInAppFiles(context: Context): List<InAppFile> = withContext(Dispatchers.IO) {
    val dir = File(context.filesDir, AttachmentRepository.UploadDirName)
    dir.listFiles()
        ?.filter { it.isFile && it.length() > 0L }
        ?.sortedByDescending { it.lastModified() }
        ?.mapNotNull(::inAppFileOf)
        .orEmpty()
}

// 文件 → 可复用条目：扩展名甄别图片（落盘时扩展名即 mime 的忠实记录），其余归文件。
// 文档展示名 = 落盘机器名原样（原始名未随拷贝保存，不发明误导名；去重轮次可加元数据表补真名）。
private fun inAppFileOf(file: File): InAppFile? {
    val url = Uri.fromFile(file).toString()
    val isImage = isImageFileName(file.name)
    val name = file.name
    val part = if (isImage) ChatMessagePart.Image(url) else ChatMessagePart.Document(url, name)
    return InAppFile(
        part = part,
        name = name,
        path = file.absolutePath,
        sizeBytes = file.length(),
        lastModified = file.lastModified(),
        isImage = isImage,
    )
}

// 图片扩展名甄别（与本仓附件落盘扩展名口径一致：extensionFor 只产这些图片后缀）。
internal fun isImageFileName(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
        lower.endsWith(".gif") || lower.endsWith(".webp")
}

// 附件（图片/文件）承载的本地 url；文本/思考/工具分片返回 null（供引用守卫取路径）。
internal fun ChatMessagePart.fileUrlOrNull(): String? = when (this) {
    is ChatMessagePart.Image -> url
    is ChatMessagePart.Document -> url
    else -> null
}

// 落库 url → 本地路径（守卫查询键）；非本地 file:// 返回 null。
internal fun ChatMessagePart.localPathOrNull(): String? = fileUrlOrNull()?.let { AttachmentPaths.localPathOf(it) }
