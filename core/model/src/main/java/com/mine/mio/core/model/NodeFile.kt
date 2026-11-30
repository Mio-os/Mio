package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 节点文件默认文本读取上限（2MB）：单页只读源码查看与轻量预览的统一口径，超出走窗口化或本地缓存。
const val NODE_FILE_READ_MAX_BYTES: Int = 2 * 1024 * 1024

// 节点文件元信息（本机/云端统一协议，供交付物卡、聊天文档卡与打开路由判定文本/二进制）。
@Serializable
data class NodeFileStat(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val isText: Boolean,
    val lastModified: Long = 0L,
    val etag: String = "",
)

// 节点文本文件读取快照（超出 maxBytes 头部截断并置 truncated = true）。
@Serializable
data class NodeFileText(
    val path: String,
    val name: String,
    val text: String,
    val encoding: String = "UTF-8",
    val totalBytes: Long = 0L,
    val truncated: Boolean = false,
)

// 节点已落盘文档附件条目（本地与云端应用内文档库及上传回执统一模型）。
@Serializable
data class StoredDocument(
    val url: String,
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long = 0L,
)
