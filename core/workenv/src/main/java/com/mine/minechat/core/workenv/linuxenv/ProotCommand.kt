package com.mine.minechat.core.workenv.linuxenv

import java.io.File

/**
 * proot argv 纯函数（M2方案 §3.4，拍板 M2-D9/D11；argv 形态参照 MR ProotShellRunner——参考边界①）。
 * 宿主侧零 shell 字符串拼接：命令文本只进容器内 `/bin/sh -c` 的**位置参数** `$2`（eval 只求值一次），
 * host 只当 argv 搬运工（M1 铁律延续）。系统目录 `/dev /proc /sys` **在场才绑**（判据可注入供 JVM 单测）。
 */
object ProotCommand {

    /** 容器内工作区挂载点（= 宿主 `envs/<id>/files/`）。 */
    const val WORKSPACE_DIR = "/workspace"

    /** 容器内外部根挂载点（M7：公共存储根 / 子集目录；未开启 = 不存在）。 */
    const val EXT_DIR = "/ext"

    /** 容器内宿主工具 farm 挂载点（bin/ 身份 bind，进 PATH 尾段）。 */
    const val FARM_DIR = "/opt/mcbin"

    /** 容器 shell = Alpine 自带 ash（bash 不预装，AI 可 apk 自装——M2-D11）。 */
    const val SHELL = "/bin/sh"

    /** 容器 PATH = 标准六段 + farm 尾段（rg/jq/busybox 免 apk 直用）。 */
    const val PATH_VALUE = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$FARM_DIR"

    /** 单发形态 `$0`（惯例程序名位，无实义）。 */
    const val ONESHOT_PROGRAM = "mc"

    /** 单发脚本：cd 走 `$1`、命令走 `$2` 位置参数防转义（MR 同款，命令文本只求值一次）。 */
    const val ONESHOT_SCRIPT = "cd -- \"\$1\" && eval \"\$2\""

    private const val TMP_DIR = "/tmp"
    private val SYSTEM_BINDS = listOf("/dev", "/proc", "/sys")

    /** cwd 归一：空 → /workspace；容器绝对路径（`/` 开头）→ 原样；其余按相对 /workspace 归一。 */
    fun containerCwd(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return WORKSPACE_DIR
        if (trimmed.startsWith("/")) return trimmed
        return "${WORKSPACE_DIR}/${trimmed.trim('/')}"
    }

    /**
     * 完整 argv（M2-D9/D11 全形态）：
     * `proot --kill-on-exit --root-id --link2symlink -r <root> -w <cwd>`
     * + 四固定 bind（files→/workspace、envTmp→/tmp、farm→/opt/mcbin、nativeLibraryDir 身份 bind〔绝对路径
     * 符号链接目标在容器内仍有效〕）+ 系统目录在场才绑 + `env -i` 净环境五件 + [tail]（sh 两形态）。
     */
    fun argv(
        prootExec: File,
        rootDir: File,
        cwd: String,
        workspaceDir: File,
        envTmpDir: File,
        binFarmDir: File,
        nativeLibraryDir: File,
        tail: List<String>,
        hostDirExists: (String) -> Boolean = { File(it).exists() },
        /** M7：外部根；非空时追加 `-b external:/ext`（/workspace 恒 files/）。 */
        externalDir: File? = null,
    ): List<String> {
        val command = mutableListOf(
            prootExec.absolutePath,
            "--kill-on-exit", "--root-id", "--link2symlink",
            "-r", rootDir.absolutePath,
            "-w", cwd,
            "-b", "${workspaceDir.absolutePath}:$WORKSPACE_DIR",
            "-b", "${envTmpDir.absolutePath}:$TMP_DIR",
            "-b", "${binFarmDir.absolutePath}:$FARM_DIR",
            "-b", "${nativeLibraryDir.absolutePath}:${nativeLibraryDir.absolutePath}",
        )
        externalDir?.let { command += listOf("-b", "${it.absolutePath}:$EXT_DIR") }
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
        command += tail
        return command
    }

    /** 单发尾部：`/bin/sh -c <脚本> mc <cwd> <command>`（位置参数防转义六段形）。 */
    fun oneshotTail(cwd: String, command: String): List<String> =
        listOf(SHELL, "-c", ONESHOT_SCRIPT, ONESHOT_PROGRAM, cwd, command)

    /** 常驻会话尾部：裸 `/bin/sh`（stdin/stdout 管道，哨兵帧定界归 [ShellSession]）。 */
    fun sessionTail(): List<String> = listOf(SHELL)

    /**
     * ProcessBuilder environment 三件（非 argv）：PROOT_LOADER = loader 绝对路径；
     * PROOT_TMP_DIR/TMPDIR = 宿主 `workenv/tmp/`——**必设**（T13 真机发现：构建内嵌 Termux
     * 缺省路径本机缺席，不设则 loader 拷入失败告警）。
     */
    fun env(prootLoader: File, tmpDir: File): Map<String, String> = mapOf(
        "PROOT_LOADER" to prootLoader.absolutePath,
        "PROOT_TMP_DIR" to tmpDir.absolutePath,
        "TMPDIR" to tmpDir.absolutePath,
    )
}
