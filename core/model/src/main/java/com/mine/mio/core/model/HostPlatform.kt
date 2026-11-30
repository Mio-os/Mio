package com.mine.mio.core.model

/**
 * 统一节点运行模式（全平台正交矩阵，零例外，仅出厂默认值不同）：
 * - [EMBEDDED]：本地单进程直连内核（Android 默认）；
 * - [SERVER]：独立 Server 进程对外暴露 `/api/v1`，本机客户端默认连 `127.0.0.1`，也可被局域网/公网连接（Windows / Linux 默认）。
 */
enum class NodeRuntimeMode(val wire: String) {
    EMBEDDED("embedded"),
    SERVER("server"),
    ;

    val isServer: Boolean get() = this == SERVER
    val isEmbedded: Boolean get() = this == EMBEDDED

    companion object {
        fun parse(raw: String?): NodeRuntimeMode? = when (raw?.trim()?.lowercase()) {
            "embedded", "local", "single" -> EMBEDDED
            "server", "daemon", "dual", "headless" -> SERVER
            else -> null
        }
    }
}

/**
 * 统一宿主运行平台标识（单一真相）：
 * 启动入口只需声明或探测一次平台（Android / Windows / Linux），
 * 核心层按此分流默认运行模式、工具编目、工作区 Shell、插件运行时与自托管环境。
 */
enum class HostPlatform(
    val wire: String,
    val displayName: String,
    val defaultRuntimeMode: NodeRuntimeMode,
) {
    ANDROID("android", "Android", NodeRuntimeMode.EMBEDDED),
    WINDOWS("windows", "Windows", NodeRuntimeMode.SERVER),
    LINUX("linux", "Linux", NodeRuntimeMode.SERVER),
    ;

    val isAndroid: Boolean get() = this == ANDROID
    val isWindows: Boolean get() = this == WINDOWS
    val isLinux: Boolean get() = this == LINUX
    val isDesktopOrServer: Boolean get() = this != ANDROID

    companion object {
        fun parse(raw: String?): HostPlatform? = when (raw?.trim()?.lowercase()) {
            "android" -> ANDROID
            "windows", "win", "win32", "win64" -> WINDOWS
            "linux" -> LINUX
            else -> null
        }

        fun detectJvm(
            osName: String = System.getProperty("os.name").orEmpty(),
            vmName: String = System.getProperty("java.vm.name").orEmpty(),
            runtimeName: String = System.getProperty("java.runtime.name").orEmpty(),
        ): HostPlatform = when {
            vmName.contains("Dalvik", ignoreCase = true) ||
                runtimeName.contains("Android", ignoreCase = true) -> ANDROID
            osName.contains("Windows", ignoreCase = true) -> WINDOWS
            else -> LINUX
        }
    }
}
