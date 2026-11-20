package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

// LinuxEnvRepository 实现：每工作区一个容器，状态与安装链由 RootfsInstaller 按 envId 驱动；
// 失败态一律可读文本（null = 成功），绝不抛业务异常，取消先重抛。
class LinuxEnvRepositoryImpl(
    private val installer: RootfsInstaller,
) : LinuxEnvRepository {

    override val defaultContainerUrl: String get() = installer.defaultUrl()

    override suspend fun install(envId: String, url: String): String? = installer.install(envId, url = url)

    override fun startInstall(envId: String, url: String): Boolean = installer.startInstall(envId, url = url)

    override val status: Flow<Map<String, LinuxEnvStatus>> = installer.status

    override val installFailures: Flow<Map<String, String>> get() = installer.failures

    override fun clearInstallFailure(envId: String) = installer.clearFailure(envId)

    override suspend fun reinstall(envId: String, url: String): String? = installer.reinstall(envId, url = url)

    override suspend fun uninstall(envId: String): String? = withContext(Dispatchers.IO) {
        try {
            installer.uninstall(envId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "卸载容器失败：${e.readable()}"
        }
    }

    override suspend fun imageInfo(envId: String): RootfsImageInfo? = installer.imageInfo(envId)

    override fun statusOf(envId: String): LinuxEnvStatus = installer.statusOf(envId)

    override fun containerPath(envId: String): String = installer.rootTreePath(envId)
}

// 异常 → 人读片段（message 优先，缺则类名），只拼进可读错误，绝不外抛
private fun Exception.readable(): String = message ?: javaClass.simpleName
