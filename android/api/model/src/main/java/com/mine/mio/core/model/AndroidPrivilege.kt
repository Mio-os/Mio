package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// Android 三层执行特权档位（顺序即权限阶梯）：
// STANDARD = 应用自身 UID（默认，零静默提权）；
// ADB = Shizuku Shell UID 2000；
// ROOT = 超级用户 UID 0（Magisk / KernelSU / APatch 等 su）。
@Serializable
enum class AndroidPrivilegeTier {
    STANDARD,
    ADB,
    ROOT;

    fun atLeast(required: AndroidPrivilegeTier): Boolean = ordinal >= required.ordinal

    companion object {
        fun parse(raw: String?): AndroidPrivilegeTier = when (raw?.trim()?.uppercase()) {
            "ADB" -> ADB
            "ROOT" -> ROOT
            else -> STANDARD
        }
    }
}

// Android 特权通道实态快照（探测结果 + 用户配置；供设置页、宏与执行路由共用）
@Serializable
data class AndroidPrivilegeStatus(
    val configuredTier: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
    // 全局默认执行轨（target=auto 时生效，始终钳制在 configuredTier 之内）：
    // STANDARD = 走原生 App UID；ADB = 默认走 Shizuku；ROOT = 默认走 su。
    val defaultShellTrack: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
    val effectiveTier: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
    val adbReady: Boolean = false,
    val adbIsRoot: Boolean = false,
    // 零弹窗静态检查结果：设备常见路径存在可执行 su，或 Shizuku 已以 root 身份运行。
    val suDetected: Boolean = false,
    val rootAvailable: Boolean = false,
    val rootProvider: String = "",
    val effectiveUid: Int = -1,
)
