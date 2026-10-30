package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.coroutines.flow.Flow

/**
 * 工作区容器仓库（M2 · L2 proot → **M4 容器归工作区**，2026-10-29 用户裁定「一个工作区就是一个容器」）。
 *
 * **形态**：容器是工作区的一部分（`envs/<envId>/rootfs/`），随工作区创建而待装、随删除而消失。
 * **没有**全局容器列表、没有登记表、没有绑定/选择——一个区只可能有一个容器，装或没装。
 * 接口在此，实现 [com.mine.minechat.core.workenv.linuxenv.LinuxEnvRepositoryImpl] 住 core:workenv。
 * 失败态 = 可读文本（install/uninstall 返回非 null）或 Broken 态，绝不抛业务异常。
 * 镜像源 = 内置官方条目（代码写死，[com.mine.minechat.core.workenv.linuxenv.RootfsRegistry]），
 * **sha256 一律不校验**（2026-10-29 用户令）。
 *
 * 设计档案 → `design/功能/workenv/M4方案.md`。
 */
interface LinuxEnvRepository {

    /** 内置容器的官方主源链接（安装弹窗**默认填充值**；未适配本机 ABI = ""）。 */
    val defaultContainerUrl: String

    /** 下载安装该工作区的容器（[url] 空 = 内置官方镜像；非空 = 自定义链接）；已是 Installed 则免动作。null = 成功。 */
    suspend fun install(envId: String, url: String = ""): String?

    /**
     * **后台受理安装**：立即返回，安装在进程级作用域继续跑——发起方页面随时可能被销毁，
     * 安装不得随之取消。返 false = 拒受理（该区已在装）。结果经 [status] / [installFailures] 反馈。
     */
    fun startInstall(envId: String, url: String = ""): Boolean

    /** 全工作区容器状态流（envId → 五态）。 */
    val status: Flow<Map<String, LinuxEnvStatus>>

    /** 后台安装失败文本（envId → 可读文本；不落盘，故必须另走此流）。UI 展示后 [clearInstallFailure]。 */
    val installFailures: Flow<Map<String, String>>

    /** 清除某区已展示过的后台安装失败文本（防重放）。 */
    fun clearInstallFailure(envId: String)

    /** 重装 = 新树成功后删旧树（磁盘峰值 2×rootfs 知情项）；返回语义同 [install]。 */
    suspend fun reinstall(envId: String, url: String = ""): String?

    /** 卸载 = 只删本区容器目录；文件八件套零影响。null = 成功。 */
    suspend fun uninstall(envId: String): String?

    /** 已装容器信息快照；未安装或损坏到无 meta = null。 */
    suspend fun imageInfo(envId: String): RootfsImageInfo?

    /** 该区容器状态现取（「配置」页「有/没有」判定源）。 */
    fun statusOf(envId: String): LinuxEnvStatus

    /** 该区容器落盘绝对路径（从手机根目录起写）——「配置」页路径展示。 */
    fun containerPath(envId: String): String
}
