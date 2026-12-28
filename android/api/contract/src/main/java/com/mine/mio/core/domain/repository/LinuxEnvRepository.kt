package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import kotlinx.coroutines.flow.Flow

// 工作环境独立 Linux 容器工具链仓库（Android proot Alpine，每个工作环境独立拥有 envs/<envId>/rootfs/）。
interface LinuxEnvRepository {

    // 内置官方主源链接（安装弹窗默认填充值；未适配本机 ABI = ""）
    val defaultContainerUrl: String

    // 下载安装指定工作环境容器（url 空 = 官方镜像）；已装则免动作；null = 成功
    suspend fun install(envId: String, url: String = ""): String?

    // 后台受理安装：立即返回、进程级作用域继续跑；false = 拒受理（同区已在装）
    fun startInstall(envId: String, url: String = ""): Boolean

    // 全区容器状态流（envId → 五态）
    val status: Flow<Map<String, LinuxEnvStatus>>

    // 后台安装失败文本（envId → 可读文本，不落盘）；UI 展示后 clearInstallFailure
    val installFailures: Flow<Map<String, String>>

    // 清除已展示过的后台安装失败文本（防重放）
    fun clearInstallFailure(envId: String)

    // 重装 = 新树成功后删旧树；返回语义同 install
    suspend fun reinstall(envId: String, url: String = ""): String?

    // 卸载 = 删本工作环境容器目录，不影响工作区真实目录；null = 成功
    suspend fun uninstall(envId: String): String?

    // 已装容器信息快照；未安装或损坏到无 meta = null
    suspend fun imageInfo(envId: String): RootfsImageInfo?

    // 单工作环境容器状态现取
    fun statusOf(envId: String): LinuxEnvStatus

    // 单工作环境容器落盘绝对路径
    fun containerPath(envId: String): String
}
