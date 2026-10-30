package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.WORKENV_READ_MAX_BYTES
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats

/**
 * 工作区文件面仓库（**用户侧**：浏览/预览/导入/导出/统计/能力档案）。
 *
 * **视野 = 容器根 `/`**（2026-10-29 用户裁定「他有这个工作区的所有权」）：
 * - 路径以**容器视角**给出：`""` = `/`（rootfs），`workspace/...` = 真实数据（`files/`），`tmp/...` = `tmp/`；
 * - `/workspace` 与 `/tmp` 是 proot 注入的挂载点，**磁盘上不存在**，由实现转发到真实目录；
 * - **不做对人的防范**：系统目录同样可读可写可删，删坏了重装容器即可；
 * - 越界仍返回 null/false、绝不抛异常（可读错误文本归调用方拼）。
 *
 * AI 侧的 `workenv_*` 工具**不经本接口**，仍直接走 core:workenv 引擎并锁在 `files/` 内
 * （防的是 AI，不是人——两条消费面边界不同）。
 */
interface WorkEnvFileRepository {
    /** 列目录（目录优先 + 名称序，500 条截断）；null = 工作区不存在或路径非法。 */
    suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>?

    /** 读文本（超 [maxBytes] 头部截断，truncated = true）；null = 不存在/非文件/路径非法。 */
    /**
     * 把文件内容**原样字节复制**到 [dest]（不做文本解码）。
     * 用途：二进制文件（ELF/图片/压缩包）导出到缓存后交给系统 `ACTION_VIEW` 打开
     * ——由外部 App 自己渲染，宿主绝不把二进制当文本塞进 Compose Text（否则主线程排版爆算卡死）。
     * 返回 true = 成功。实现方负责建父目录与 IO 线程。
     */
    suspend fun exportTo(envId: String, relPath: String, dest: java.io.File): Boolean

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
     * （每枚最长 3s 超时），绝不可在主线程即取。
     */
    suspend fun capabilities(): WorkEnvCapability
}