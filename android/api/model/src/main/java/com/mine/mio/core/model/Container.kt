package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 容器文件读取上限（字节）：domain 接口默认参数与容器引擎共用的唯一权威值，超限截断返回
const val CONTAINER_READ_MAX_BYTES: Int = 512 * 1024

// 容器挂载根常量（仅 proot 容器路径策略使用）；会话默认工作目录留空 "" 表示跟随当前节点默认目录
const val DEFAULT_WORKSPACE_CWD = "/workspace"

// Linux 容器资产：仅承载隔离容器运行时标识与生命周期元数据，与宿主机工作区目录完全解耦
@Serializable
data class Container(
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

// 容器内一个文件/目录条目（列表与搜索结果共用）；relPath 相对容器根、`/` 分隔
@Serializable
data class ContainerFileEntry(
    val name: String,
    val relPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModified: Long = 0L,
)

// 容器体量快照（详情页「基本信息」与列表页副标题用）
@Serializable
data class ContainerStats(
    val fileCount: Int,
    val totalBytes: Long,
)

// 文本读取结果：超限时头部截断，truncated = true 且 totalBytes 报全量字节数
@Serializable
data class ContainerFileText(
    val text: String,
    val truncated: Boolean = false,
    val totalBytes: Long = 0L,
    // 二进制文件：文本面为空、不可当文本渲染；UI 改走导出 + ACTION_VIEW 交系统打开
    val binary: Boolean = false,
    // 检测到的编码名（如 "UTF-8" / "GB18030"）：编辑器保存时必须按原编码写回，
    // 否则 GBK 文件会被当成 UTF-8 存成乱码、原内容永久损毁
    val encoding: String = "UTF-8",
)

// 设备能力档案（详情页「能力档案」区展示；CapabilityProbe 真 exec 探测，惰性一次 + 内存缓存）
@Serializable
data class ContainerCapability(
    val abi: String,
    val ripgrep: Boolean,
    val toybox: Boolean,
    val detail: String = "",
    val proot: Boolean = false,
    val rootfsStatus: String = "",
    val osName: String = "",
    val shellName: String = "",
    val supportsContainer: Boolean = true,
)
