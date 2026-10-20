package com.mine.minechat.core.workenv.linuxenv

/**
 * 注册表镜像规格（M2方案 §3.3）：一条 = 一个可安装 rootfs 的完整取件信息。
 * [urls] 按 failover 顺序排列（主源在前）；[sha256]/[sizeBytes] 抄官方发布件硬编码——
 * 用户永不输入 URL，镜像升级 = 改常量出新 imageId（旧树可并存至新装成功，M2方案 §2.3）。
 */
data class RootfsImageSpec(
    val imageId: String,
    val displayName: String,
    val version: String,
    /** Linux 侧 ABI 名（aarch64），参与 imageId 与下载路径。 */
    val abi: String,
    val urls: List<String>,
    val sha256: String,
    val sizeBytes: Long,
)

/**
 * rootfs 注册表（M2-D5：全局共享单份镜像；首版单条目 Alpine，无切换 UI）。
 *
 * 版本钉死 = 实施日（2026-10-04）latest-stable 点版本 3.24.2；sha256 抄官方 `.sha256` 校验件；
 * 四源实测（2026-10-04）：dl-cdn / 阿里 / 中科大可达，tuna 当前网络 403 ⇒ 钉 failover 末位兜底。
 * ABI 收敛（2026-10-05 用户拍板）：x86_64 在原生 Android 真机已绝迹 ⇒ 全线只登记 aarch64，
 * x86_64 设备 specFor = null（Doctor 判 Broken 可读原因，安装链自然拒绝而非装完跑不起来）。
 */
object RootfsRegistry {

    private const val ALPINE_VERSION = "3.24.2"
    private const val ALPINE_BRANCH = "v3.24"

    /** failover 顺序 = 官方主源 → 国内镜像（tuna 末位，见类注实测）。 */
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

    /** Android ABI → 注册镜像：arm64-v8a→aarch64；其余（x86_64/armeabi-v7a/x86 等）= null（ABI 收敛，见类注）。 */
    fun specFor(androidAbi: String): RootfsImageSpec? = when (androidAbi) {
        "arm64-v8a" -> specs.first { it.abi == "aarch64" }
        else -> null
    }

    /** Android ABI → Linux 侧 ABI 名（自定义容器 spec 用，M3）：arm64-v8a→aarch64，其余原样。 */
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
