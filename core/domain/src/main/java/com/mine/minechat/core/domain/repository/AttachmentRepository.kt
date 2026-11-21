package com.mine.minechat.core.domain.repository

// 附件文件仓库：收口 filesDir/upload/ 里附件文件的生命周期（选择即落真相目录，实现在 core/repository）
// 孤儿文件（选完没发）统一由差集清扫 [sweepOrphans] 兜底
interface AttachmentRepository {
    suspend fun retainExistingImages() = Unit

    // 差集清扫：删除 upload/ 下无任何消息分片引用且早于年龄闸门的文件，返回删除个数
    suspend fun sweepOrphans(keepYoungerThanMs: Long = DefaultKeepYoungerThanMs): Int

    companion object {
        // 附件真相目录名（filesDir/ 下）
        const val UploadDirName = "upload"
        const val ImageDraftDirName = ".image-drafts"

        // 差集清扫年龄闸门默认值：5 分钟，避免误删仍在编辑中的附件
        const val DefaultKeepYoungerThanMs = 5 * 60 * 1000L
    }
}
