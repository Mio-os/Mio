package com.mine.minechat.core.model

// 单个助手的数据占用：文本字节 + 图片/文件磁盘大小，按助手聚合；仅供「数据详情」页一次性计算
data class AssistantUsage(
    val assistantId: String,
    val assistantName: String,
    val assistantAvatar: String,
    val textBytes: Long = 0L,
    val imageBytes: Long = 0L,
    val documentBytes: Long = 0L,
) {
    // 该助手全部会话占用的磁盘空间（文本字节 + 图片 + 文件）
    val totalBytes: Long get() = textBytes + imageBytes + documentBytes
}

// 应用数据占用快照：文本字节、图片/文件磁盘大小、按助手聚合；进入「数据详情」页时计算一次
data class StorageStats(
    val textBytes: Long = 0L,
    val imageBytes: Long = 0L,
    val documentBytes: Long = 0L,
    // 文本字符数，口径 = Unicode 码点数（一个 astral 字符计 1，贴合 UI「共 N 个字符」直觉）
    val textCharCount: Long = 0L,
    val imageCount: Int = 0,
    val documentCount: Int = 0,
    val assistantUsages: List<AssistantUsage> = emptyList(),
) {
    val totalBytes: Long get() = textBytes + imageBytes + documentBytes
}
