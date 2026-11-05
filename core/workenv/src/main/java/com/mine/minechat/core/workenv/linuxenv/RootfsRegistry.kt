package com.mine.minechat.core.workenv.linuxenv

// 注册表镜像规格：一条 = 一个可安装 rootfs 的取件信息；urls 按 failover 顺序（主源在前）。
data class RootfsImageSpec(
    val imageId: String,
    val displayName: String,
    val version: String,
    // Linux 侧 ABI 名（aarch64），参与 imageId 与下载路径
    val abi: String,
    val urls: List<String>,
    val sha256: String,
    val sizeBytes: Long,
)

// rootfs 注册表：内置官方镜像常量（首版单条目 Alpine 3.24.2，四源 failover，tuna 末位兜底）。
// ABI 收敛：只登记 aarch64，其余 ABI specFor = null（安装链自然拒绝）。
object RootfsRegistry {

    private const val ALPINE_VERSION = "3.24.2"
    private const val ALPINE_BRANCH = "v3.24"

    // failover 顺序 = 官方主源 → 国内镜像（tuna 末位兜底）
    private val MIRRORS = listOf(
        "https://dl-cdn.alpinelinux.org",
        "https://mirrors.aliyun.com",
        "https://mirrors.ustc.edu.cn",
        "https://mirrors.tuna.tsinghua.edu.cn",
    )

    val specs: List<RootfsImageSpec> = listOf(
        alpineSpec(
            abi = "aarch64",
            sha256 = "9bf70a7f18ea44094cbb5f70c58f9af129c8214745743db0e68e5502cc2ce773",
            sizeBytes = 4_028_030L,
        ),
    )

    // Android ABI → 注册镜像：arm64-v8a→aarch64；其余 = null（ABI 收敛）
    fun specFor(androidAbi: String): RootfsImageSpec? = when (androidAbi) {
        "arm64-v8a" -> specs.first { it.abi == "aarch64" }
        else -> null
    }

    // Android ABI → Linux 侧 ABI 名（自定义容器 spec 用）：arm64-v8a→aarch64，其余原样
    fun linuxAbi(androidAbi: String): String = when (androidAbi) {
        "arm64-v8a" -> "aarch64"
        else -> androidAbi
    }

    private fun alpineSpec(abi: String, sha256: String, sizeBytes: Long) = RootfsImageSpec(
        imageId = "alpine-$ALPINE_VERSION-$abi",
        displayName = "Alpine Linux $ALPINE_VERSION（$abi）",
        version = ALPINE_VERSION,
        abi = abi,
        urls = MIRRORS.map {
            "$it/alpine/$ALPINE_BRANCH/releases/$abi/alpine-minirootfs-$ALPINE_VERSION-$abi.tar.gz"
        },
        sha256 = sha256,
        sizeBytes = sizeBytes,
    )
}
