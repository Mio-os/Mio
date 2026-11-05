package com.mine.minechat.core.model

// Linux 环境状态机：容器列表页渲染与能力档案活状态行的唯一判据；任何缺腿 = Broken
sealed interface LinuxEnvStatus {

    // 未安装（或已卸载）：UI 主按钮 =「下载安装」
    data object NotInstalled : LinuxEnvStatus

    // 下载中：percent = 0..100，负值 = 不定量
    data class Downloading(val percent: Int) : LinuxEnvStatus

    // 解压中：entries = 已落地条目数（无总量 ⇒ UI 走不定量形态）
    data class Extracting(val entries: Int) : LinuxEnvStatus

    // 已安装：image = 容器镜像信息（状态卡数据源）
    data class Installed(val image: RootfsImageInfo) : LinuxEnvStatus

    // 损坏：reason 可读原因，UI 提示重装
    data class Broken(val reason: String) : LinuxEnvStatus
}

// rootfs 容器镜像信息（meta.json 的 domain 投影）；verified = 安装时 sha256 硬验过（自定义未填 = false，UI 标红）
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

// 容器登记条目 domain 投影（containers.json / 默认配置合成）；sha256 空 = 未校验容器（列表页标红警示）
data class ContainerInfo(
    val imageId: String,
    val displayName: String,
    val url: String,
    val sha256: String = "",
    val builtin: Boolean = false,
)

// 容器列表行 = 登记条目 × 各自五态（容器列表页数据源）
data class ContainerState(
    val info: ContainerInfo,
    val status: LinuxEnvStatus,
)

// LinuxEnvRepository.addContainer 结果：error = 可读错误文本（null = 成功），container = 新登记条目
data class AddContainerResult(
    val error: String? = null,
    val container: ContainerInfo? = null,
)
