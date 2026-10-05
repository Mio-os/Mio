package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.WORKENV_READ_MAX_BYTES
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats

/**
 * 工作区文件面仓库（用户侧：浏览/预览/导入/导出/统计/能力档案；接口在此，实现在 core:workenv 模块）。
 * AI 侧的八件套 `workenv_*` 工具不经本接口，直接走 core:workenv 引擎（两条消费面共用同一 PathGuard 与限额）。
 * 路径一律相对工作区根（`files/` 子树）、`/` 分隔；一切实现必须过 PathGuard（canonical + 前缀校验），
 * 越界/非法路径 = null 或 false，绝不抛异常（可读错误文本归调用方拼）。
 */
interface WorkEnvFileRepository {
    /** 列目录（目录优先 + 名称序，500 条截断）；null = 工作区不存在或路径非法。 */
    suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>?

    /** 读文本（超 [maxBytes] 头部截断，truncated = true）；null = 不存在/非文件/路径非法。 */
    suspend fun readText(
        envId: String,
        relPath: String,
        maxBytes: Int = WORKENV_READ_MAX_BYTES,
    ): WorkEnvFileText?

    /**
     * SAF 导入落位（用户侧上限 20MB，与 AI 写入的 2MB 是两把尺子）；同名自动 ` (1)` 后缀。
     * @return 实际落位的相对路径；null = 超限/工作区不存在/写入失败。
     */
    suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String?

    /** 删文件或目录（递归）；false = 不存在/路径非法/拒绝删根。 */
    suspend fun delete(envId: String, relPath: String): Boolean

    /** 整包导出 `files/` 子树为 zip 字节（20MB 上限，超限 null）；供 SAF CreateDocument 两段式写回。 */
    suspend fun exportZip(envId: String): ByteArray?

    /** 体量快照（递归遍历实算，一次性非流）。 */
    suspend fun stats(envId: String): WorkEnvStats

    /**
     * 设备能力档案（Probe 惰性缓存）。**suspend + IO 调度**：进程内首调要真 exec 多枚二进制
     * （每枚最长 3s 超时），绝不可在主线程即取（2026-10-05 冷启动首进详情卡顿根因）。
     */
    suspend fun capabilities(): WorkEnvCapability
}
