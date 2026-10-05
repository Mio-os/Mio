package com.mine.minechat.core.model

/**
 * Linux 环境（M2 · L2 proot/rootfs）状态机：LinuxEnvScreen 渲染与能力档案活状态行的唯一判据。
 * 已装判据 = 镜像 meta 在 + imageId 匹配当前注册表 spec + `root/bin/sh` isFile；任何缺腿 = [Broken]。
 * 设计档案 → `design/功能/workenv/M2方案.md` §3.3（RootfsDoctor 同款五态）。
 */
sealed interface LinuxEnvStatus {

    /** 未安装（或已卸载）：UI 主按钮 =「下载安装」。 */
    data object NotInstalled : LinuxEnvStatus

    /** 下载中：[percent] = 已收字节 0..100（双段进度条第一段）。 */
    data class Downloading(val percent: Int) : LinuxEnvStatus

    /** 解压中：[entries] = 已落地条目数（双段进度条第二段，无总量 ⇒ UI 走不定量形态）。 */
    data class Extracting(val entries: Int) : LinuxEnvStatus

    /** 已安装：[image] = 注册表镜像信息（状态卡数据源）。 */
    data class Installed(val image: RootfsImageInfo) : LinuxEnvStatus

    /** 损坏（meta 缺 / imageId 失配 / bin/sh 缺 / 安装失败残留）：[reason] 可读原因，UI 提示重装。 */
    data class Broken(val reason: String) : LinuxEnvStatus
}

/**
 * rootfs 注册表镜像信息（`workenv/rootfs/<imageId>/meta.json` 的 domain 投影）。
 * 注册表全局共享一份镜像（M2-D5）：工作区经自身 meta 的 `rootfsId` 软绑定（`''` = 跟随默认镜像），
 * 删工作区不删镜像；首版单条目（Alpine）无切换 UI。
 */
data class RootfsImageInfo(
    val imageId: String,
    val displayName: String,
    val version: String,
    val abi: String,
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val installedAt: Long = 0L,
)
