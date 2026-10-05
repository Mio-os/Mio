package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.coroutines.flow.Flow

/**
 * Linux 环境仓库（M2 · L2）：rootfs 注册表镜像的安装链 + 状态面。
 * 接口在此，实现 `LinuxEnvRepositoryImpl` 住 core:workenv `linuxenv/`（T14 已落地）；
 * 消费方 = feature:workenv LinuxEnvScreen（管理页）与 CapabilityProbe（rootfsStatus 摘要）。
 * 失败态 = 可读文本（install 系返回非 null）或 [LinuxEnvStatus.Broken]，绝不抛业务异常；
 * 镜像不随包——运行时官方源下载 + sha256 全串硬验（源表代码写死，用户永不输入 URL）。
 * 设计档案 → `design/功能/workenv/M2方案.md` §3.3。
 */
interface LinuxEnvRepository {

    /** 状态机流：NotInstalled / Downloading(pct) / Extracting(entries) / Installed(image) / Broken(reason)。 */
    val status: Flow<LinuxEnvStatus>

    /** 下载安装默认镜像（多源 failover + sha256 硬验 + staging 原子换位 + 五修）。null = 成功，非 null = 可读错误文本。 */
    suspend fun install(): String?

    /** 重装 = 新树成功后删旧树（磁盘峰值 2×rootfs 知情项）；返回语义同 [install]。 */
    suspend fun reinstall(): String?

    /** 卸载镜像（删注册表目录）；文件八件套零影响（分层降级成立）。null = 成功，非 null = 可读错误文本。 */
    suspend fun uninstall(): String?

    /** 已装镜像信息快照；未安装或损坏到无 meta = null。 */
    suspend fun imageInfo(): RootfsImageInfo?
}
