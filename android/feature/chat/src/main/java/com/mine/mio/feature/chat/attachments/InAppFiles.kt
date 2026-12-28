package com.mine.mio.feature.chat.attachments

import android.content.Context
import android.net.Uri
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.MediaRepository
import kotlinx.coroutines.flow.first
import com.mine.mio.core.model.ChatMessagePart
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

// 经当前节点 AttachmentRepository 列出非图片文档（本机扫 filesDir/upload/，云端拉服务端文档库，节点严格隔离）。
internal suspend fun listInAppDocuments(attachments: AttachmentRepository): List<InAppFile> =
    attachments.listDocuments().map { doc ->
        InAppFile(
            part = ChatMessagePart.Document(doc.url, doc.name),
            name = doc.name,
            path = AttachmentPaths.localPathOf(doc.url) ?: doc.url,
            sizeBytes = doc.sizeBytes,
            lastModified = doc.lastModified,
            isImage = false,
        )
    }

internal suspend fun listInAppImages(media: MediaRepository): List<InAppFile> =
    media.images().first().map { entry ->
        InAppFile(ChatMessagePart.Image(entry.reference), "", "", 0L, entry.time ?: 0L, true)
    }

// 文件 → 可复用条目：归一化分类甄别图片（与导入面 partOf 同一权威，不再各持一张扩展名小表），
// 其余归文件。文档展示名 = 落盘机器名原样（原始名未随拷贝保存，不发明误导名；去重轮次可加元数据表补真名）。
private fun inAppFileOf(file: File): InAppFile? {
    val url = Uri.fromFile(file).toString()
    val isImage = isImageFile(file.name, FileClassifier.readHead(file))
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

// 图片甄别（导入 partOf / 应用内库共用判据）：魔数+扩展名归一化分类，Image 型才归图片——
// heic/bmp/tiff 等旧白名单漏掉的图也能正确进 vision 通道，伪装图片的二进制归文件。
internal fun isImageFile(name: String, head: ByteArray): Boolean =
    FileClassifier.classify(name, head).kind == FileKind.Image

// 附件（图片/文件）承载的本地 url；文本/思考/工具分片返回 null（供引用守卫取路径）。
internal fun ChatMessagePart.fileUrlOrNull(): String? = when (this) {
    is ChatMessagePart.Image -> url
    is ChatMessagePart.Document -> url
    else -> null
}

// 落库 url → 本地路径（守卫查询键）；非本地 file:// 返回 null。
internal fun ChatMessagePart.localPathOrNull(): String? = fileUrlOrNull()?.let { AttachmentPaths.localPathOf(it) }
