package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.WORKENV_READ_MAX_BYTES
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.core.model.text.WindowedTextSource

// 工作区文件面仓库（用户侧）：浏览/预览/导入/导出/统计/能力档案，视野 = 容器根 /
// AI 侧 workenv_* 工具不经本接口（直接走 core:workenv 引擎锁在 files/ 内）
interface WorkEnvFileRepository {
    // 列目录（目录优先 + 名称序，500 条截断）；null = 工作区不存在或路径非法
    suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>?

    // 原样字节复制到 dest（不解码），供二进制文件导出后交系统 ACTION_VIEW 打开；true = 成功
    suspend fun exportTo(envId: String, relPath: String, dest: java.io.File): Boolean

    // 读文本（超 maxBytes 头部截断，truncated = true）；null = 不存在/非文件/路径非法。
    // maxBytes 缺省 = AI 工具的读取口径（512KB）；**编辑器必须显式传自己的容量档**，
    // 否则 512KB 以上文件一打开就是截断态（被迫只读），编辑器形同虚设。
    suspend fun readText(
        envId: String,
        relPath: String,
        maxBytes: Int = WORKENV_READ_MAX_BYTES,
    ): WorkEnvFileText?

    // SAF 导入落位（用户侧上限 20MB）；同名自动 ` (1)` 后缀。返回实际落位相对路径，null = 失败
    suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String?

    // 新建空文件或目录（落位 relDir）；false = 工作区不存在/名称非法/同名已存在
    suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean): Boolean

    // 删文件或目录（递归）；false = 不存在/路径非法/拒绝删根
    suspend fun delete(envId: String, relPath: String): Boolean

    // 写文本（编辑器的保存通道）：自动建父目录、临时文件 + 原子替换；
    // encodingName = 读进来时检测到的编码（WorkEnvFileText.encoding），按原编码写回防毁文件；
    // false = 工作区不存在/路径非法/超写入上限
    suspend fun writeText(
        envId: String,
        relPath: String,
        content: String,
        encodingName: String = "UTF-8",
    ): Boolean

    // 打开窗口化只读源（M1.5 大文件只读档）：整份不进内存，按行窗口读盘，可看至 200MB。
    // null = 工作区不存在/路径非法/不是文件。
    // ⚠ 调用方必须自行 close()；行索引在建源时流式扫一过（大文件约一秒级），
    // 故只应在确定要展示时才建，不要拿它做存在性探测。
    suspend fun openWindowed(envId: String, relPath: String): WindowedTextSource?

    // 整包导出 files/ 子树为 zip 字节（20MB 上限，超限 null）
    suspend fun exportZip(envId: String): ByteArray?

    // 体量快照（递归实算，一次性非流）
    suspend fun stats(envId: String): WorkEnvStats

    // 设备能力档案（Probe 惰性缓存）；suspend + IO 调度，不可主线程调用
    suspend fun capabilities(): WorkEnvCapability
}