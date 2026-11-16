package com.mine.minechat.core.model

// 工作区读取上限（字节）：domain 接口默认参数与 core:workenv 引擎共用的唯一权威值，超限截断返回
const val WORKENV_READ_MAX_BYTES: Int = 512 * 1024
const val DEFAULT_WORKSPACE_CWD = "/workspace"

// 工作环境：app 私有区的一棵目录树，助手软引用绑定；AI 经 workenv_* 显式工具读写，零隐式注入
data class WorkEnv(
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

// 工作区内一个文件/目录条目（列表与搜索结果共用）；relPath 相对工作区根、`/` 分隔
data class WorkEnvFileEntry(
    val name: String,
    val relPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModified: Long = 0L,
)

// 工作区体量快照（详情页「基本信息」与列表页副标题用）
data class WorkEnvStats(
    val fileCount: Int,
    val totalBytes: Long,
)

// 文本读取结果：超限时头部截断，truncated = true 且 totalBytes 报全量字节数
data class WorkEnvFileText(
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
data class WorkEnvCapability(
    val abi: String,
    val ripgrep: Boolean,
    val busybox: Boolean,
    val jq: Boolean,
    val toybox: Boolean,
    val detail: String = "",
    val proot: Boolean = false,
    val rootfsStatus: String = "",
)
