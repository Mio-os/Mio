package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.model.AddContainerResult
import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * [LinuxEnvRepository] 实现（M3 多容器形态，M3方案 §3.2/§3.3）：
 * 登记面（[ContainerRegistry] 添加/删除/解析）+ 安装链（[RootfsInstaller] 每容器状态机）。
 * [containers] = 登记表 × 全容器状态 combine；失败态一律可读文本（null = 成功），绝不抛业务异常。
 */
class LinuxEnvRepositoryImpl(
    private val registry: ContainerRegistry,
    private val installer: RootfsInstaller,
) : LinuxEnvRepository {

    override val containers: Flow<List<ContainerState>> =
        combine(installer.status, registry.changes) { statuses, _ ->
            registry.list().map { entry ->
                ContainerState(
                    info = entry.toInfo(),
                    status = statuses[entry.id] ?: LinuxEnvStatus.NotInstalled,
                )
            }
        }.flowOn(Dispatchers.IO)

    override val defaultContainerUrl: String get() = registry.defaultUrl()

    override suspend fun addContainer(url: String, sha256: String): AddContainerResult =
        withContext(Dispatchers.IO) {
            val (entry, error) = registry.add(url, sha256)
            if (entry != null) installer.refresh(entry.id) // 已有树（重添加）也能翻新状态
            AddContainerResult(error = error, container = entry?.toInfo())
        }

    override suspend fun install(imageId: String): String? = installer.install(imageId)

    override suspend fun reinstall(imageId: String): String? = installer.reinstall(imageId)

    override suspend fun uninstall(imageId: String): String? = installer.uninstall(imageId)

    override suspend fun removeContainer(imageId: String): String? = withContext(Dispatchers.IO) {
        // 先卸树（装务进行中 = 可读错误，登记保留可重试）；再删登记（内置对齐条目 registry 拒删）
        installer.uninstall(imageId)?.let { return@withContext it }
        registry.remove(imageId)
    }

    override suspend fun imageInfo(imageId: String): RootfsImageInfo? = installer.imageInfo(imageId)
}

/** 登记条目 → domain 投影。 */
internal fun ContainerEntry.toInfo() = ContainerInfo(
    imageId = id,
    displayName = displayName,
    url = url,
    sha256 = sha256,
    builtin = builtin,
)

/**
 * [LinuxEnvStatus] → 能力档案 rootfsStatus 人读摘要（CapabilityProbe.get() 现取消费；
 * 详情页「Linux 环境」活状态行同源文案，M2方案 §3.6）。
 */
internal fun linuxEnvStatusSummary(status: LinuxEnvStatus): String = when (status) {
    LinuxEnvStatus.NotInstalled -> "未安装"
    is LinuxEnvStatus.Downloading ->
        if (status.percent >= 0) "下载中（${status.percent}%）" else "下载中" // 负值 = 不定量（M3）
    is LinuxEnvStatus.Extracting -> "解压中（${status.entries} 条目）"
    is LinuxEnvStatus.Installed -> "已安装（${status.image.displayName} ${status.image.version}）"
    is LinuxEnvStatus.Broken -> "损坏（${status.reason}）"
}
