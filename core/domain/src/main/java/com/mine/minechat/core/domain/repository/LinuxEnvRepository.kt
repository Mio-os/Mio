package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.AddContainerResult
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.coroutines.flow.Flow

/**
 * Linux 环境仓库（M2 · L2 → M3 多容器）：容器登记（添加/删除）+ 安装链 + 全容器状态面。
 * 接口在此，实现 `LinuxEnvRepositoryImpl` 住 core:workenv `linuxenv/`；
 * 消费方 = feature:workenv 容器列表页与 CapabilityProbe（rootfsStatus 摘要）。
 * 失败态 = 可读文本（install 系/add/remove 返回非 null）或 Broken 态，绝不抛业务异常。
 * 镜像口径（M3-D1）：**内置官方条目**源表代码写死 + sha256 全串硬验；
 * **自定义条目**用户输链接、sha256 可选——空 = 未校验装（UI 标红知情项），填了 = 全串硬验不符拒装。
 * 设计档案 → `design/功能/workenv/M3方案.md` §3.2/§3.3。
 */
interface LinuxEnvRepository {

    /** 容器列表流：登记条目（containers.json）× 各自五态；登记增删/任一容器状态变化即发射。 */
    val containers: Flow<List<ContainerState>>

    /** 内置默认容器的官方主源链接（添加弹窗占位符 + 空输回退；本机 ABI 未适配 = ""）。 */
    val defaultContainerUrl: String

    /** 添加容器登记：URL 与内置官方链接逐字相同 ⇒ 条目对齐内置 imageId（官方 sha256 预填硬验，忽略用户输入）。 */
    suspend fun addContainer(url: String, sha256: String): AddContainerResult

    /** 下载安装该容器（多源 failover〔内置条目〕+ sha256 分验 + staging 原子换位 + 五修）。null = 成功。 */
    suspend fun install(imageId: String): String?

    /**
     * **后台受理安装**（添加容器一条龙）：立即返回，安装在进程级作用域继续跑——
     * 发起方页面随时可能被销毁，安装不得随之取消。返 false = 拒受理（同容器已在装）。
     * 结果经 [containers] 五态与 [installFailures] 反馈，**无人可等待返回值**。
     */
    fun startInstall(imageId: String): Boolean

    /** 后台安装失败文本（imageId → 可读文本；不落盘，故必须另走此流）。UI 展示后 [clearInstallFailure]。 */
    val installFailures: Flow<Map<String, String>>

    /** 清除某容器已展示过的后台安装失败文本（防重放）。 */
    fun clearInstallFailure(imageId: String)

    /** 重装 = 新树成功后删旧树（磁盘峰值 2×rootfs 知情项）；返回语义同 [install]。 */
    suspend fun reinstall(imageId: String): String?

    /** 卸载 = 只删该镜像目录（其他容器树不动）；文件八件套零影响。null = 成功，非 null = 可读错误文本。 */
    suspend fun uninstall(imageId: String): String?

    /** 删除容器（仅自定义条目，M3-D8）：先卸树再删登记；内置对齐条目只可卸载。null = 成功。 */
    suspend fun removeContainer(imageId: String): String?

    /** 已装容器信息快照；未安装或损坏到无 meta = null。 */
    suspend fun imageInfo(imageId: String): RootfsImageInfo?
}
