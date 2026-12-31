package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.RootfsImageInfo
import kotlinx.coroutines.flow.Flow

// Linux 容器运行时仓库（Android proot Alpine，每个容器独立拥有 containers/<containerId>/rootfs/）。
interface ContainerRuntimeRepository {

    // 内置官方主源链接（安装弹窗默认填充值；未适配本机 ABI = ""）
    val defaultContainerUrl: String

    // 下载安装指定容器 rootfs（url 空 = 官方镜像）；已装则免动作；null = 成功
    suspend fun install(containerId: String, url: String = ""): String?

    // 后台受理安装：立即返回、进程级作用域继续跑；false = 拒受理（同容器已在装）
    fun startInstall(containerId: String, url: String = ""): Boolean

    // 全容器运行时状态流（containerId → 五态）
    val status: Flow<Map<String, ContainerRuntimeStatus>>

    // 后台安装失败文本（containerId → 可读文本，不落盘）；UI 展示后 clearInstallFailure
    val installFailures: Flow<Map<String, String>>

    // 清除已展示过的后台安装失败文本（防重放）
    fun clearInstallFailure(containerId: String)

    // 重装 = 新树成功后删旧树；返回语义同 install
    suspend fun reinstall(containerId: String, url: String = ""): String?

    // 卸载 = 删本容器 rootfs 目录，不影响工作区真实目录；null = 成功
    suspend fun uninstall(containerId: String): String?

    // 已装容器信息快照；未安装或损坏到无 meta = null
    suspend fun imageInfo(containerId: String): RootfsImageInfo?

    // 单容器状态现取
    fun statusOf(containerId: String): ContainerRuntimeStatus

    // 单容器落盘绝对路径
    fun containerPath(containerId: String): String
}
