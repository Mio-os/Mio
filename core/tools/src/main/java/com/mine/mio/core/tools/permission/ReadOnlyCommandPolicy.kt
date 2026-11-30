package com.mine.mio.core.tools.permission

// 数据驱动的只读安全命令策略表、高危命令识别与前缀提取/匹配器（纯 Kotlin，零外部依赖）。
// 保守原则（fail-closed）：未显式证明只读的命令/参数一律返回 false（走审批），绝不以黑名单假设未知命令安全。
internal object ReadOnlyCommandPolicy {

    // 任意无写/执行选项的简单只读命令（命令本身不提供写盘或执行外部程序选项）
    private val SIMPLE_READONLY = setOf(
        "ls", "dir", "pwd", "stat", "file", "wc", "head", "tail", "cat", "less", "more",
        "du", "df", "realpath", "dirname", "basename", "readlink", "which", "whereis",
        "ps", "uname", "whoami", "id", "date", "uptime", "free", "hostname", "lsblk", "lscpu",
        "ss", "netstat", "rg", "grep", "egrep", "fgrep", "echo", "printf", "true", "false", "test", "[",
    )

    // 高危命令：审批卡强提醒并禁止生成「记住前缀」选项
    private val HIGH_RISK_EXECUTABLES = setOf(
        "rm", "rmdir", "dd", "mkfs", "fdisk", "parted", "chmod", "chown", "chgrp",
        "sudo", "su", "doas", "kill", "killall", "pkill", "shutdown", "reboot", "halt", "poweroff",
        "eval", "exec", "source",
    )

    // 带稳定二级子命令的工具（如 git commit:* / npm run:* / docker compose:*）
    private val TWO_TOKEN_PREFIX_TOOLS = setOf(
        "git", "npm", "pnpm", "yarn", "npx", "bun", "docker", "kubectl", "helm",
        "cargo", "go", "pip", "pip3", "uv", "poetry", "apt", "apt-get", "apk", "brew",
        "systemctl", "service", "adb", "fastboot", "gh", "az", "aws", "gcloud",
    )

    private val FIND_FORBIDDEN_FLAGS = setOf(
        "-exec", "-execdir", "-ok", "-okdir", "-delete", "-fprint", "-fprint0", "-fprintf", "-fls",
    )

    private val GIT_DANGEROUS_GLOBAL_FLAGS = setOf(
        "-c", "-C", "--git-dir", "--work-tree", "--exec-path", "--config-env", "--namespace",
    )

    private val GIT_READONLY_SUBCOMMANDS = setOf(
        "status", "log", "diff", "show", "rev-parse", "ls-files", "ls-tree", "describe", "shortlog", "blame",
    )

    private val GIT_BRANCH_WRITE_FLAGS = setOf(
        "-d", "-D", "-m", "-M", "-c", "-C", "-f", "--delete", "--move", "--copy",
        "--force", "--set-upstream-to", "--unset-upstream", "--edit-description",
    )

    private val DOCKER_READONLY_SUBCOMMANDS = setOf("ps", "logs", "inspect", "images", "info", "version", "stats")
    private val KUBECTL_READONLY_SUBCOMMANDS = setOf("get", "describe", "logs", "version", "cluster-info", "top")

    fun isReadOnly(argv: List<String>, hasUnquotedWildcard: Boolean): Boolean {
        if (argv.isEmpty()) return false
        val rawExe = argv[0]
        val exe = baseName(rawExe)
        val args = argv.drop(1)

        // 剥离透明只读探测 `command -v / -V`
        if (exe == "command") {
            return args.isNotEmpty() && (args[0] == "-v" || args[0] == "-V")
        }

        if (exe in SIMPLE_READONLY) {
            // 对 grep/rg 拒绝可能执行外部程序的极端参数；常规只读放行
            if (exe == "rg" && args.any { it == "--pre" || it.startsWith("--pre=") }) return false
            return true
        }

        return when (exe) {
            "tree" -> args.none { it == "-o" || it.startsWith("-o") || it == "--output" }
            "find" -> isReadOnlyFind(args)
            "git" -> isReadOnlyGit(args)
            "docker" -> args.firstOrNull() in DOCKER_READONLY_SUBCOMMANDS && args.none { it == "--follow" || it == "-f" }
            "kubectl" -> args.firstOrNull() in KUBECTL_READONLY_SUBCOMMANDS && args.none { it == "--watch" || it == "-w" }
            "ip" -> isReadOnlyIp(args)
            "tar" -> !hasUnquotedWildcard && isReadOnlyTar(args)
            "unzip" -> !hasUnquotedWildcard && isReadOnlyUnzip(args)
            "where", "findstr" -> isReadOnlyWindowsQuery(exe, args)
            else -> false
        }
    }

    fun highRiskReason(argv: List<String>): String? {
        if (argv.isEmpty()) return null
        val exe = baseName(argv[0])
        val args = argv.drop(1)
        if (exe in HIGH_RISK_EXECUTABLES) return "高危系统/删除命令：$exe"
        if (exe in setOf("sh", "bash", "zsh", "dash", "ash") && args.any { it == "-c" }) {
            return "嵌套 Shell 执行：$exe -c"
        }
        if (exe in setOf("cmd", "cmd.exe") && args.any { it.equals("/c", ignoreCase = true) }) {
            return "嵌套 CMD 执行"
        }
        if (exe in setOf("powershell", "powershell.exe", "pwsh", "pwsh.exe") &&
            args.any { it.equals("-c", ignoreCase = true) || it.equals("-command", ignoreCase = true) || it.equals("-enc", ignoreCase = true) }
        ) {
            return "嵌套 PowerShell 执行"
        }
        if (exe == "git") {
            val sub = firstGitSubcommand(args)
            if (sub == "push" && args.any { it == "-f" || it == "--force" || it.startsWith("--force-with-lease") }) {
                return "高危 Git 操作：强制推送"
            }
            if (sub == "reset" && args.any { it == "--hard" }) return "高危 Git 操作：git reset --hard"
            if (sub == "clean" && args.any { it.startsWith("-") && ('f' in it || it == "--force") }) {
                return "高危 Git 操作：git clean 强制清理"
            }
        }
        if (exe == "docker" && args.firstOrNull() in setOf("rm", "rmi", "prune")) {
            return "高危 Docker 删除操作：docker ${args.first()}"
        }
        if (exe == "docker" && args.size >= 2 && args[0] == "system" && args[1] == "prune") {
            return "高危 Docker 清理操作：docker system prune"
        }
        if (exe == "kubectl" && args.firstOrNull() in setOf("delete", "apply", "patch", "replace")) {
            return "高危集群变更操作：kubectl ${args.first()}"
        }
        return null
    }

    // 为非只读、非高危的单个静态命令生成可记忆的动作前缀（如 "gradle:*"、"ssh:*"、"npm run:*"、"git commit:*"）。
    fun suggestPrefix(argv: List<String>): String? {
        if (argv.isEmpty()) return null
        if (highRiskReason(argv) != null) return null
        val rawExe = argv[0]
        if (rawExe.isBlank() || rawExe.any { it.isWhitespace() || it == '*' }) return null
        val exe = baseName(rawExe)
        if (exe in TWO_TOKEN_PREFIX_TOOLS) {
            val sub = argv.drop(1).firstOrNull { !it.startsWith("-") }
            if (sub != null && isSafeSubcommandToken(sub)) {
                return "$rawExe $sub:*"
            }
        }
        return "$rawExe:*"
    }

    // 令牌边界精确前缀匹配："npm run:*" 仅匹配 ["npm", "run", ...]，绝不误匹配 ["npm", "runner"]。
    fun matchesPrefix(argv: List<String>, pattern: String): Boolean {
        if (argv.isEmpty()) return false
        val trimmed = pattern.trim()
        if (!trimmed.endsWith(":*")) return false
        val prefixTokens = trimmed.removeSuffix(":*").trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (prefixTokens.isEmpty() || argv.size < prefixTokens.size) return false
        return prefixTokens.indices.all { i -> argv[i] == prefixTokens[i] }
    }

    private fun isSafeSubcommandToken(token: String): Boolean =
        token.length in 1..32 && token.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == ':' }

    private fun isReadOnlyFind(args: List<String>): Boolean =
        args.none { arg ->
            arg in FIND_FORBIDDEN_FLAGS || arg.startsWith("-fprint") || arg.startsWith("-exec") || arg.startsWith("-ok")
        }

    private fun isReadOnlyGit(args: List<String>): Boolean {
        if (args.isEmpty()) return false
        if (args.size == 1 && (args[0] == "--version" || args[0] == "-v")) return true
        // 检查子命令前的全局参数区
        var idx = 0
        while (idx < args.size && args[idx].startsWith("-")) {
            val flag = args[idx]
            if (flag in GIT_DANGEROUS_GLOBAL_FLAGS ||
                GIT_DANGEROUS_GLOBAL_FLAGS.any { flag.startsWith("$it=") }
            ) return false
            if (flag == "--no-pager" || flag == "-p" || flag == "--paginate") {
                idx++
                continue
            }
            return false
        }
        if (idx >= args.size) return false
        val sub = args[idx]
        val subArgs = args.drop(idx + 1)
        if (sub in GIT_READONLY_SUBCOMMANDS) {
            if (sub == "grep" && subArgs.any { it == "-O" || it == "--open-files-in-pager" || it == "--textconv" }) return false
            return true
        }
        if (sub == "grep") {
            return subArgs.none { it == "-O" || it == "--open-files-in-pager" || it == "--textconv" }
        }
        if (sub == "branch") {
            if (subArgs.any { it in GIT_BRANCH_WRITE_FLAGS || it.startsWith("--set-upstream") }) return false
            // 无位置参数（或仅带 --list）才视为只读列举，避免 `git branch new-name` 创建分支
            val hasList = subArgs.any { it == "-l" || it == "--list" }
            val positionals = subArgs.filterNot { it.startsWith("-") }
            return positionals.isEmpty() || hasList
        }
        if (sub == "tag") {
            val positionals = subArgs.filterNot { it.startsWith("-") }
            return positionals.isEmpty() && subArgs.none { it == "-d" || it == "-a" || it == "-s" || it == "-f" }
        }
        if (sub == "remote") {
            return subArgs.isEmpty() || (subArgs.size == 1 && (subArgs[0] == "-v" || subArgs[0] == "--verbose"))
        }
        return false
    }

    private fun firstGitSubcommand(args: List<String>): String? =
        args.firstOrNull { !it.startsWith("-") }

    private fun isReadOnlyIp(args: List<String>): Boolean {
        val target = args.firstOrNull { !it.startsWith("-") } ?: return false
        if (target !in setOf("addr", "address", "a", "route", "r", "link", "l", "neigh")) return false
        val rest = args.dropWhile { it != target }.drop(1).filterNot { it.startsWith("-") }
        return rest.isEmpty() || rest.first() in setOf("show", "list", "ls")
    }

    private fun isReadOnlyTar(args: List<String>): Boolean {
        if (args.isEmpty()) return false
        if (args.any {
                it == "-I" || it.startsWith("--use-compress-program") ||
                    it.startsWith("--checkpoint-action") || it == "--to-command" || it.startsWith("--to-command=")
            }
        ) return false
        val first = args[0]
        val hasListFlag = args.any { it == "-t" || it == "--list" || (it.startsWith("-") && !it.startsWith("--") && 't' in it) } ||
            (!first.startsWith("-") && 't' in first && first.all { it in "tvzjJf" })
        if (!hasListFlag) return false
        val hasWriteFlag = args.any {
            it in setOf("-x", "--extract", "--get", "-c", "--create", "-r", "--append", "-u", "--update", "--delete") ||
                (it.startsWith("-") && !it.startsWith("--") && it.drop(1).any { c -> c in "xcru" })
        }
        return !hasWriteFlag
    }

    private fun isReadOnlyUnzip(args: List<String>): Boolean {
        if (args.isEmpty()) return false
        if (args.any { it == "--" || it == "-" }) return false
        var hasInspect = false
        for (a in args) {
            if (a.startsWith("-")) {
                val flags = a.drop(1)
                if (flags.isEmpty() || flags.any { it !in "lvtqC" }) return false
                if (flags.any { it in "lvt" }) hasInspect = true
            }
        }
        return hasInspect
    }

    private fun isReadOnlyWindowsQuery(exe: String, args: List<String>): Boolean {
        if (args.any { it.startsWith("-") }) return false
        if (exe == "findstr" && args.any { it.contains("\\\\") }) return false
        return true
    }

    private fun baseName(raw: String): String =
        raw.substringAfterLast('/').substringAfterLast('\\').lowercase()
}
