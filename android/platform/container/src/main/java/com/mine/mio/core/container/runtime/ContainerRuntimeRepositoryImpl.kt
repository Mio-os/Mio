package com.mine.mio.core.container.runtime

import com.mine.mio.core.domain.repository.ContainerRuntimeRepository
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.RootfsImageInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

// ContainerRuntimeRepository 实现：每工作区一个容器，状态与安装链由 RootfsInstaller 按 envId 驱动；
// 失败态一律可读文本（null = 成功），绝不抛业务异常，取消先重抛。
class ContainerRuntimeRepositoryImpl(
    private val installer: RootfsInstaller,
) : ContainerRuntimeRepository {

    override val defaultContainerUrl: String get() = installer.defaultUrl()

    override suspend fun install(containerId: String, url: String): String? = installer.install(containerId, url = url)

    override fun startInstall(containerId: String, url: String): Boolean = installer.startInstall(containerId, url = url)

    override val status: Flow<Map<String, ContainerRuntimeStatus>> = installer.status

    override val installFailures: Flow<Map<String, String>> get() = installer.failures

    override fun clearInstallFailure(containerId: String) = installer.clearFailure(containerId)

    override suspend fun reinstall(containerId: String, url: String): String? = installer.reinstall(containerId, url = url)

    override suspend fun uninstall(containerId: String): String? = withContext(Dispatchers.IO) {
        try {
            installer.uninstall(containerId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "卸载容器失败：${e.readable()}"
        }
    }

    override suspend fun imageInfo(containerId: String): RootfsImageInfo? = installer.imageInfo(containerId)

    override fun statusOf(containerId: String): ContainerRuntimeStatus = installer.statusOf(containerId)

    override fun containerPath(containerId: String): String = installer.rootTreePath(containerId)
}

// 异常 → 人读片段（message 优先，缺则类名），只拼进可读错误，绝不外抛
private fun Exception.readable(): String = message ?: javaClass.simpleName
