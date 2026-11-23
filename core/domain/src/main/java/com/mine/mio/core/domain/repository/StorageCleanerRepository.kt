package com.mine.mio.core.domain.repository

// 手动存储清理分类（严格遵循「只清硬连接孤儿与过期暂存，绝不碰工作区/知识库/全局记忆等软引用资产」）。
enum class OrphanCategory(
    val title: String,
    val description: String,
) {
    SESSION_LOGS("无主会话日志", "已删除会话遗留的事件日志与无引用快照"),
    MEDIA_HARD_LINKS("无主头像与背景", "换图或删助手后残留的旧头像与背景图片"),
    UPLOAD_ATTACHMENTS("无主聊天附件", "不再被任何消息引用的上传文件"),
    SESSION_AUX_FILES("无主会话附属文件", "已删除会话遗留的任务清单、目标与收件箱"),
    ORPHAN_MEMORY("跨库孤儿记忆", "指向已不存在会话或助手的记忆记录（不动全局记忆）"),
    PLUGIN_RESIDUES("插件孤儿残留", "无对应插件的残留私有数据、过期暂存与废弃旧路由"),
    TEMP_DOWNLOADS("临时下载暂存", "工作区中断的镜像下载暂存（不动任何工作区）"),
}

data class OrphanCategoryReport(
    val category: OrphanCategory,
    val itemCount: Int,
    val bytes: Long,
)

data class OrphanScanReport(
    val categories: List<OrphanCategoryReport>,
    val scannedAt: Long = System.currentTimeMillis(),
) {
    val totalCount: Int get() = categories.sumOf { it.itemCount }
    val totalBytes: Long get() = categories.sumOf { it.bytes }
    val isEmpty: Boolean get() = totalCount == 0
}

data class OrphanCleanResult(
    val deletedItems: Int,
    val freedBytes: Long,
)

// 数据详情页手动「扫描与清理」端口：scanOrphans 严格只读，cleanOrphans 按用户确认分类执行清理。
interface StorageCleanerRepository {
    suspend fun scanOrphans(): OrphanScanReport
    suspend fun cleanOrphans(categories: Set<OrphanCategory> = OrphanCategory.entries.toSet()): OrphanCleanResult
}
