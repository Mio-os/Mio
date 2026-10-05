package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.coroutines.flow.Flow

/**
 * [LinuxEnvRepository] 实现（第 16 仓库接口的 core:workenv 侧落地，M2方案 §3.3）：
 * 全部委托 [RootfsInstaller]——状态机流、安装/重装/卸载（null = 成功，非 null = 可读错误文本）、
 * 镜像信息快照。体例照 [com.mine.minechat.core.workenv.WorkEnvRepositoryImpl]。
 */
class LinuxEnvRepositoryImpl(private val installer: RootfsInstaller) : LinuxEnvRepository {

    override val status: Flow<LinuxEnvStatus> = installer.status

    override suspend fun install(): String? = installer.install()

    override suspend fun reinstall(): String? = installer.reinstall()

    override suspend fun uninstall(): String? = installer.uninstall()

    override suspend fun imageInfo(): RootfsImageInfo? = installer.imageInfo()
}

/**
 * [LinuxEnvStatus] → 能力档案 rootfsStatus 人读摘要（CapabilityProbe.get() 现取消费；
 * T17 详情页「Linux 环境」活状态行同源文案，M2方案 §3.6）。
 */
internal fun linuxEnvStatusSummary(status: LinuxEnvStatus): String = when (status) {
    LinuxEnvStatus.NotInstalled -> "未安装"
    is LinuxEnvStatus.Downloading -> "下载中（${status.percent}%）"
    is LinuxEnvStatus.Extracting -> "解压中（${status.entries} 条目）"
    is LinuxEnvStatus.Installed -> "已安装（${status.image.displayName} ${status.image.version}）"
    is LinuxEnvStatus.Broken -> "损坏（${status.reason}）"
}
