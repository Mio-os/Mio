package com.mine.minechat.core.model

/**
 * Linux 环境（M2 · L2 proot/rootfs）状态机：容器列表页渲染与能力档案活状态行的唯一判据。
 * 已装判据 = 镜像 meta 在 + imageId 匹配解析出的 spec + `root/bin/sh` isFile；任何缺腿 = [Broken]。
 * 设计档案 → `design/功能/workenv/M2方案.md` §3.3 / `M3方案.md`（多容器）。
 */
sealed interface LinuxEnvStatus {

    /** 未安装（或已卸载）：UI 主按钮 =「下载安装」。 */
    data object NotInstalled : LinuxEnvStatus

    /** 下载中：[percent] = 已收字节 0..100；**负值 = 不定量**（自定义容器无总字节数，M3）。 */
    data class Downloading(val percent: Int) : LinuxEnvStatus

    /** 解压中：[entries] = 已落地条目数（双段进度条第二段，无总量 ⇒ UI 走不定量形态）。 */
    data class Extracting(val entries: Int) : LinuxEnvStatus

    /** 已安装：[image] = 容器镜像信息（状态卡数据源）。 */
    data class Installed(val image: RootfsImageInfo) : LinuxEnvStatus

    /** 损坏（meta 缺 / imageId 失配 / bin/sh 缺 / 安装失败残留）：[reason] 可读原因，UI 提示重装。 */
    data class Broken(val reason: String) : LinuxEnvStatus
}

/**
 * rootfs 容器镜像信息（`workenv/rootfs/<imageId>/meta.json` 的 domain 投影）。
 * [verified] = 安装时 sha256 全串硬验过（M3）：内置官方条目恒 true；自定义条目未填 sha256 = false（UI 标红知情项）。
 */
data class RootfsImageInfo(
    val imageId: String,
    val displayName: String,
    val version: String,
    val abi: String,
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val installedAt: Long = 0L,
    val verified: Boolean = true,
)

/**
 * 容器登记条目 domain 投影（`workenv/containers.json` / 默认配置合成，M3-D5）。
 * [sha256] 空 = 未校验容器（M3-D1 风险自负口径，列表页标红警示）；[builtin] = 与内置官方条目对齐。
 */
data class ContainerInfo(
    val imageId: String,
    val displayName: String,
    val url: String,
    val sha256: String = "",
    val builtin: Boolean = false,
)

/** 容器列表行 = 登记条目 × 各自五态（M3 容器列表页数据源）。 */
data class ContainerState(
    val info: ContainerInfo,
    val status: LinuxEnvStatus,
)

/** [com.mine.minechat.core.domain.repository.LinuxEnvRepository.addContainer] 结果：error = 可读错误文本（null = 成功），container = 新登记条目。 */
data class AddContainerResult(
    val error: String? = null,
    val container: ContainerInfo? = null,
)
