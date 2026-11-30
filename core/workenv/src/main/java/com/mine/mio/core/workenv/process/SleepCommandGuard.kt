package com.mine.mio.core.workenv.process

// 前台空等拦截器（对齐 ZCode 04-bash.md）：
// 阻止模型在前台用 `sleep 30` 干等占住整个回合，引导改用后台运行或等待完成通知。
object SleepCommandGuard {

    const val MIN_BLOCKED_SECONDS = 25.0

    private val SLEEP_SEGMENT = Regex("""^sleep\s+(\d+(?:\.\d*)?)\s*$""")
    private val SIMPLE_REDIR = Regex("""(?:\d*>>?|\d*<&|\d*>&|&>>?)\s*\S+""")

    // 返回拒绝理由；null 表示放行。
    fun blockReason(command: String, runInBackground: Boolean): String? {
        if (runInBackground) return null
        val trimmed = command.trim()
        if (trimmed.isEmpty() || trimmed.length > 10_000) return null
        val segments = splitTopLevel(trimmed)
        if (segments.isEmpty()) return null
        val firstRaw = segments.first().trim()
        if (firstRaw.isEmpty()) return null
        // 子 shell、控制结构、前置环境变量赋值（FOO=1 sleep 30）按保守策略放行
        if (firstRaw.startsWith("(") || firstRaw.startsWith("{") || firstRaw.startsWith("!") ||
            firstRaw.startsWith("time ") || firstRaw.contains('=')
        ) {
            return null
        }
        val cleaned = SIMPLE_REDIR.replace(firstRaw, "").trim()
        val match = SLEEP_SEGMENT.matchEntire(cleaned) ?: return null
        val seconds = match.groupValues[1].toDoubleOrNull() ?: return null
        if (seconds < MIN_BLOCKED_SECONDS) return null
        val displaySec = if (seconds == seconds.toLong().toDouble()) seconds.toLong().toString() else seconds.toString()
        val detail = if (segments.size == 1) {
            "禁止在前台空等 sleep $displaySec 秒。"
        } else {
            val rest = segments.drop(1).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            "禁止在前台先空等 sleep $displaySec 秒再执行后续命令（$rest）。"
        }
        return "$detail 等条件请用 run_in_background=true 跑后台循环，等已启动进程请直接等待完成通知或用 workenv_process 读取实时输出，不要用前台 sleep 轮询。"
    }

    // 轻量顶层分隔符切分（识别单/双引号与反斜杠转义，忽略引号内运算符）。
    private fun splitTopLevel(input: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        var parenDepth = 0
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (inSingle) {
                cur.append(c)
                if (c == '\'') inSingle = false
                i++
                continue
            }
            if (c == '\\' && i + 1 < input.length) {
                cur.append(c).append(input[i + 1])
                i += 2
                continue
            }
            if (inDouble) {
                cur.append(c)
                if (c == '"') inDouble = false
                i++
                continue
            }
            when (c) {
                '\'' -> {
                    inSingle = true
                    cur.append(c)
                    i++
                }
                '"' -> {
                    inDouble = true
                    cur.append(c)
                    i++
                }
                '(' -> {
                    parenDepth++
                    cur.append(c)
                    i++
                }
                ')' -> {
                    if (parenDepth > 0) parenDepth--
                    cur.append(c)
                    i++
                }
                ';', '\n' -> if (parenDepth == 0) {
                    result += cur.toString()
                    cur.clear()
                    i++
                } else {
                    cur.append(c)
                    i++
                }
                '&', '|' -> if (parenDepth == 0) {
                    // 保留重定向 2>&1 / &>file / >&2，不当成命令分隔符
                    val prev = if (i > 0) input[i - 1] else ' '
                    val next = if (i + 1 < input.length) input[i + 1] else ' '
                    if (c == '&' && (prev == '>' || next == '>')) {
                        cur.append(c)
                        i++
                    } else {
                        result += cur.toString()
                        cur.clear()
                        i += if (next == c || (c == '|' && next == '&')) 2 else 1
                    }
                } else {
                    cur.append(c)
                    i++
                }
                else -> {
                    cur.append(c)
                    i++
                }
            }
        }
        if (cur.isNotEmpty()) result += cur.toString()
        return result
    }
}
