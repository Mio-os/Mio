package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.NODE_FILE_READ_MAX_BYTES
import com.mine.mio.core.model.NodeFileStat
import com.mine.mio.core.model.NodeFileText
import java.io.File

// 统一节点文件访问仓库（本地零拷贝直通、云端 HTTP 流式落缓存；UI 严禁自行 File(path) 读节点路径）。
interface NodeFileRepository {
    // 当前归属节点标识（用于 UI 缓存键按节点隔离，切节点零串缓存）。
    val scopeNodeId: String get() = "local"

    // 查询受控文件元信息（文件名、大小、MIME、是否文本、修改时间与 ETag）；不存在或越权返回 null。
    suspend fun stat(path: String): NodeFileStat?

    // 读取文本/源码内容（超出 maxBytes 头部截断）；非文本、不存在或越权返回 null。
    suspend fun readText(path: String, maxBytes: Int = NODE_FILE_READ_MAX_BYTES): NodeFileText?

    // 获取本地可读文件句柄：
    // · 本地模式零拷贝直返原 File（零额外内存/磁盘）；
    // · 云端模式以固定缓冲区流式下载至 cacheDir 并按 ETag 304 复用。
    suspend fun openLocalCopy(path: String): File?
}
