package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.coroutines.flow.Flow

// 工作区容器仓库：一个工作区一个容器（envs/<envId>/rootfs/），随工作区创建与删除（实现在 core:workenv）
interface LinuxEnvRepository {

    // 内置官方主源链接（安装弹窗默认填充值；未适配本机 ABI = ""）
    val defaultContainerUrl: String

    // 下载安装容器（url 空 = 官方镜像）；已装则免动作；null = 成功
    suspend fun install(envId: String, url: String = ""): String?

    // 后台受理安装：立即返回、进程级作用域继续跑；false = 拒受理（该区已在装）
    fun startInstall(envId: String, url: String = ""): Boolean

    // 全工作区容器状态流（envId → 五态）
    val status: Flow<Map<String, LinuxEnvStatus>>

    // 后台安装失败文本（envId → 可读文本，不落盘）；UI 展示后 clearInstallFailure
    val installFailures: Flow<Map<String, String>>

    // 清除某区已展示过的后台安装失败文本（防重放）
    fun clearInstallFailure(envId: String)

    // 重装 = 新树成功后删旧树；返回语义同 install
    suspend fun reinstall(envId: String, url: String = ""): String?

    // 卸载 = 只删本区容器目录，文件八件套零影响；null = 成功
    suspend fun uninstall(envId: String): String?

    // 已装容器信息快照；未安装或损坏到无 meta = null
    suspend fun imageInfo(envId: String): RootfsImageInfo?

    // 该区容器状态现取（「配置」页「有/没有」判定源）
    fun statusOf(envId: String): LinuxEnvStatus

    // 该区容器落盘绝对路径（「配置」页路径展示）
    fun containerPath(envId: String): String
}
