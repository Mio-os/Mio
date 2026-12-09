package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import kotlinx.coroutines.flow.Flow

// 全局共享 Linux 容器工具链仓库（Android proot Alpine，存放在 workenv/container/rootfs/，所有工作区与日常模式共享）。
// 接口保留 envId 参数（默认 GLOBAL_CONTAINER_ID）以兼容既有 HTTP 路由契约。
interface LinuxEnvRepository {

    companion object {
        const val GLOBAL_CONTAINER_ID = "global"
    }

    // 内置官方主源链接（安装弹窗默认填充值；未适配本机 ABI = ""）
    val defaultContainerUrl: String

    // 下载安装容器（url 空 = 官方镜像）；已装则免动作；null = 成功
    suspend fun install(envId: String = GLOBAL_CONTAINER_ID, url: String = ""): String?

    // 后台受理安装：立即返回、进程级作用域继续跑；false = 拒受理（已在装）
    fun startInstall(envId: String = GLOBAL_CONTAINER_ID, url: String = ""): Boolean

    // 容器状态流（GLOBAL_CONTAINER_ID → 五态）
    val status: Flow<Map<String, LinuxEnvStatus>>

    // 后台安装失败文本（GLOBAL_CONTAINER_ID → 可读文本，不落盘）；UI 展示后 clearInstallFailure
    val installFailures: Flow<Map<String, String>>

    // 清除已展示过的后台安装失败文本（防重放）
    fun clearInstallFailure(envId: String = GLOBAL_CONTAINER_ID)

    // 重装 = 新树成功后删旧树；返回语义同 install
    suspend fun reinstall(envId: String = GLOBAL_CONTAINER_ID, url: String = ""): String?

    // 卸载 = 只删共享容器目录，工作区文件零影响；null = 成功
    suspend fun uninstall(envId: String = GLOBAL_CONTAINER_ID): String?

    // 已装容器信息快照；未安装或损坏到无 meta = null
    suspend fun imageInfo(envId: String = GLOBAL_CONTAINER_ID): RootfsImageInfo?

    // 容器状态现取
    fun statusOf(envId: String = GLOBAL_CONTAINER_ID): LinuxEnvStatus

    // 容器落盘绝对路径
    fun containerPath(envId: String = GLOBAL_CONTAINER_ID): String
}
