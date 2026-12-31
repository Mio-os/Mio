package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.CONTAINER_READ_MAX_BYTES
import com.mine.mio.core.model.ContainerCapability
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.ContainerFileText
import com.mine.mio.core.model.ContainerStats
import com.mine.mio.core.model.text.WindowedTextSource

// 容器文件面仓库（用户侧）：浏览/预览/导入/导出/统计/能力档案，视野 = 容器根 /
interface ContainerFileRepository {
    // 列目录（目录优先 + 名称序，500 条截断）；null = 容器不存在或路径非法
    suspend fun listDir(containerId: String, relPath: String): List<ContainerFileEntry>?

    // 原样字节复制到 dest（不解码），供二进制文件导出后交系统 ACTION_VIEW 打开；true = 成功
    suspend fun exportTo(containerId: String, relPath: String, dest: java.io.File): Boolean

    // 读文本（超 maxBytes 头部截断，truncated = true）；null = 不存在/非文件/路径非法。
    suspend fun readText(
        containerId: String,
        relPath: String,
        maxBytes: Int = CONTAINER_READ_MAX_BYTES,
    ): ContainerFileText?

    // SAF 导入落位（用户侧上限 20MB）；同名自动 ` (1)` 后缀。返回实际落位相对路径，null = 失败
    suspend fun importFile(containerId: String, relDir: String, name: String, bytes: ByteArray): String?

    // 新建空文件或目录（落位 relDir）；false = 容器不存在/名称非法/同名已存在
    suspend fun createEntry(containerId: String, relDir: String, name: String, isDirectory: Boolean): Boolean

    // 删文件或目录（递归）；false = 不存在/路径非法/拒绝删根
    suspend fun delete(containerId: String, relPath: String): Boolean

    // 写文本（编辑器的保存通道）：自动建父目录、临时文件 + 原子替换；
    // encodingName = 读进来时检测到的编码（ContainerFileText.encoding），按原编码写回防毁文件；
    // false = 容器不存在/路径非法/超写入上限
    suspend fun writeText(
        containerId: String,
        relPath: String,
        content: String,
        encodingName: String = "UTF-8",
    ): Boolean

    // 打开窗口化只读源（大文件只读档）：整份不进内存，按行窗口读盘，可看至 200MB。
    // null = 容器不存在/路径非法/不是文件。调用方必须自行 close()。
    suspend fun openWindowed(containerId: String, relPath: String): WindowedTextSource?

    // 整包导出 files/ 子树为 zip 字节（20MB 上限，超限 null）
    suspend fun exportZip(containerId: String): ByteArray?

    // 体量快照（递归实算，一次性非流）
    suspend fun stats(containerId: String): ContainerStats

    // 设备能力档案（Probe 惰性缓存）；suspend + IO 调度，不可主线程调用
    suspend fun capabilities(): ContainerCapability
}
