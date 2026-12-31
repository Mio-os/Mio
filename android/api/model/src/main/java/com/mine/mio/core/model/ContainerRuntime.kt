package com.mine.mio.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Linux 容器运行时状态机：容器列表页渲染与能力档案活状态行的唯一判据；任何缺腿 = Broken
@Serializable
sealed interface ContainerRuntimeStatus {

    // 未安装（或已卸载）：UI 主按钮 =「下载安装」
    @Serializable
    @SerialName("not_installed")
    data object NotInstalled : ContainerRuntimeStatus

    // 下载中：percent = 0..100，负值 = 不定量
    @Serializable
    @SerialName("downloading")
    data class Downloading(val percent: Int) : ContainerRuntimeStatus

    // 解压中：entries = 已落地条目数（无总量 ⇒ UI 走不定量形态）
    @Serializable
    @SerialName("extracting")
    data class Extracting(val entries: Int) : ContainerRuntimeStatus

    // 已安装：image = 容器镜像信息（状态卡数据源）
    @Serializable
    @SerialName("installed")
    data class Installed(val image: RootfsImageInfo) : ContainerRuntimeStatus

    // 损坏：reason 可读原因，UI 提示重装
    @Serializable
    @SerialName("broken")
    data class Broken(val reason: String) : ContainerRuntimeStatus
}

// rootfs 容器镜像信息（meta.json 的 domain 投影）
@Serializable
data class RootfsImageInfo(
    val imageId: String,
    val displayName: String,
    val version: String,
    val abi: String,
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val installedAt: Long = 0L,
)

// 容器登记条目 domain 投影（containers.json / 默认配置合成）；sha256 空 = 未校验容器（列表页标红警示）
data class ContainerInfo(
    val imageId: String,
    val displayName: String,
    val url: String,
    val sha256: String = "",
    val builtin: Boolean = false,
)
