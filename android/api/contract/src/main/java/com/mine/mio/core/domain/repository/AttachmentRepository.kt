package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.StoredDocument
import java.io.InputStream

// 附件文件仓库：收口 filesDir/upload/ 里附件文件的生命周期（选择即落当前节点真相目录，实现在 core/repository 与 core/remote）
// 孤儿文件（选完没发）统一由差集清扫 [sweepOrphans] 兜底
interface AttachmentRepository {
    suspend fun retainExistingImages() = Unit

    // 差集清扫：删除 upload/ 下无任何消息分片引用且早于年龄闸门的文件，返回删除个数
    suspend fun sweepOrphans(keepYoungerThanMs: Long = DefaultKeepYoungerThanMs): Int

    // 流式写入文档附件到当前节点 upload/ 目录（内容寻址去重，返回服务端/本机可读引用）。
    suspend fun storeDocument(fileName: String, input: InputStream): StoredDocument? = null

    // 列出当前节点 upload/ 下的非图片文档附件（按修改时间倒序）。
    suspend fun listDocuments(): List<StoredDocument> = emptyList()

    companion object {
        // 附件真相目录名（filesDir/ 下）
        const val UploadDirName = "upload"
        const val ImageDraftDirName = ".image-drafts"

        // 差集清扫年龄闸门默认值：5 分钟，避免误删仍在编辑中的附件
        const val DefaultKeepYoungerThanMs = 5 * 60 * 1000L
    }
}
