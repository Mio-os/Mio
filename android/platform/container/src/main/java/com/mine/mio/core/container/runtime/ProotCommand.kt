package com.mine.mio.core.container.runtime

import java.io.File

// proot argv 纯函数：宿主侧零 shell 字符串拼接，命令文本只进容器内 /bin/sh -c 的位置参数 $2；
// 零虚拟路径映射（不再制造 /workspace 或 /ext 虚拟目录）：工作区与外部存储一律按真实宿主机路径 1:1 透传挂载，
// 需要写入容器内部路径（如 /root/...）时由命令显式传参。系统目录 /dev /proc /sys 在场才绑（判据可注入供 JVM 单测）。
object ProotCommand {

    // 容器内全局技能根挂载点（宿主 filesDir/skills；AI 可读可写资产 + 脚本执行视野）
    const val SKILLS_DIR = "/skills"

    // 容器内宿主工具 farm 挂载点（bin/ 身份 bind，进 PATH 尾段）
    const val FARM_DIR = "/opt/mcbin"

    // 容器 shell = Alpine 自带 ash（bash 不预装，AI 可 apk 自装）
    const val SHELL = "/bin/sh"

    // 容器 PATH = 标准六段 + farm 尾段（rg 免 apk 直用）
    const val PATH_VALUE = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$FARM_DIR"

    // 单发形态 $0（惯例程序名位，无实义）
    const val ONESHOT_PROGRAM = "mc"

    // 单发脚本：cd 走 $1、命令走 $2 位置参数防转义（命令文本只求值一次）
    const val ONESHOT_SCRIPT = "cd -- \"\$1\" && eval \"\$2\""

    private const val TMP_DIR = "/tmp"
    private val SYSTEM_BINDS = listOf("/dev", "/proc", "/sys")

    // cwd 归一：空 → /；绝对路径原样；其余按根相对归一
    fun containerCwd(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "/"
        if (trimmed.startsWith("/")) return trimmed
        return "/${trimmed.trim('/')}"
    }

    // 完整 argv：proot 旗标 + 容器技术挂载 + 1:1 真实路径宿主透传挂载 + 系统目录 + env -i 净环境 + tail
    fun argv(
        prootExec: File,
        rootDir: File,
        cwd: String,
        envTmpDir: File,
        binFarmDir: File,
        nativeLibraryDir: File,
        tail: List<String>,
        hostDirExists: (String) -> Boolean = { File(it).exists() },
        // 全局技能根；非空时追加 -b skills:/skills（技能脚本原地执行）
        skillsDir: File? = null,
        // 宿主机真实目录 1:1 透传挂载（工作区真实路径、外部存储等），绝不做 /workspace 或 /ext 虚拟路径映射
        hostBinds: List<File> = emptyList(),
        // 兼容入参（非 Root PRoot 无法做内核级断网，ShellExecutor 已默认 Fail-Closed；若显式传入则只作 DNS 占位文件，且不得置于 /tmp 可写目录内）
        offlineResolvFile: File? = null,
    ): List<String> {
        val command = mutableListOf(
            prootExec.absolutePath,
            "--kill-on-exit", "--root-id", "--link2symlink",
            "-r", rootDir.absolutePath,
            "-w", cwd,
            "-b", "${envTmpDir.absolutePath}:$TMP_DIR",
            "-b", "${binFarmDir.absolutePath}:$FARM_DIR",
            "-b", "${nativeLibraryDir.absolutePath}:${nativeLibraryDir.absolutePath}",
        )
        skillsDir?.let { command += listOf("-b", "${it.absolutePath}:$SKILLS_DIR") }
        offlineResolvFile?.let { command += listOf("-b", "${it.absolutePath}:/etc/resolv.conf") }
        val reservedTargets = setOf(
            "/", TMP_DIR, FARM_DIR, SKILLS_DIR,
            nativeLibraryDir.absolutePath, rootDir.absolutePath,
        ) + SYSTEM_BINDS
        // 入口（ShellExecutor.collectHostBinds）已做 canonical/目录存在/去重；这里守住容器挂载表不被覆盖并过滤含冒号路径防 -b 分隔歧义
        hostBinds
            .map { it.absolutePath }
            .distinct()
            .filter { it !in reservedTargets && !(it.startsWith("/") && it.contains(':')) }
            .forEach { hostPath ->
                command += listOf("-b", "$hostPath:$hostPath")
            }
        SYSTEM_BINDS.filter(hostDirExists).forEach { path ->
            command += "-b"
            command += path
        }
        command += listOf(
            "/usr/bin/env", "-i",
            "HOME=/root",
            "PATH=$PATH_VALUE",
            "TERM=dumb",
            "LANG=C.UTF-8",
            "LC_ALL=C.UTF-8",
        )
        if (offlineResolvFile != null) {
            command += "MIO_SANDBOX_OFFLINE=1"
        }
        command += tail
        return command
    }

    // 单发尾部：/bin/sh -c <脚本> mc <cwd> <command>（位置参数防转义六段形）
    fun oneshotTail(cwd: String, command: String): List<String> =
        listOf(SHELL, "-c", ONESHOT_SCRIPT, ONESHOT_PROGRAM, cwd, command)

    // 常驻会话尾部：裸 /bin/sh（stdin/stdout 管道）
    fun sessionTail(): List<String> = listOf(SHELL)

    // ProcessBuilder environment 三件（非 argv）：PROOT_LOADER 与两个 tmp 目录——必设，缺则 loader 拷入失败
    fun env(prootLoader: File, tmpDir: File): Map<String, String> = mapOf(
        "PROOT_LOADER" to prootLoader.absolutePath,
        "PROOT_TMP_DIR" to tmpDir.absolutePath,
        "TMPDIR" to tmpDir.absolutePath,
    )
}
