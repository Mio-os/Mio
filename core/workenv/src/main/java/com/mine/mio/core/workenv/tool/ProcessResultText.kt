package com.mine.mio.core.workenv.tool

import com.mine.mio.core.workenv.process.ManagedProcessSnapshot
import com.mine.mio.core.workenv.process.ProcessLogReader
import com.mine.mio.core.workenv.process.ProcessState

// 终端进程结果文案拼装（纯函数）：覆盖同步完成、显式后台、超时自动转后台、实时读、列表与终态通知。
internal object ProcessResultText {

    const val NO_OUTPUT = "（无输出）"

    fun completed(snapshot: ManagedProcessSnapshot, summary: ProcessLogReader.InlineSummary): String {
        val head = buildString {
            append("exit=${snapshot.exit ?: -1} · ${snapshot.elapsedMs}ms · mode=${snapshot.mode}")
            if (summary.truncated) {
                append(" · 完整日志已保留在 jobs/${snapshot.id}.log（process_id=${snapshot.id}，可用 workenv_process 读取）")
            }
        }
        val body = summary.text.trimEnd()
        return if (body.isEmpty()) "$head\n$NO_OUTPUT" else "$head\n$body"
    }

    fun backgrounded(
        snapshot: ManagedProcessSnapshot,
        promotedFromTimeout: Boolean,
        waitSeconds: Int,
        tailPreview: String,
        notify: Boolean,
        isAndroidDaemon: Boolean,
        notifyAfterSeconds: Int? = null,
    ): String = buildString {
        if (promotedFromTimeout) {
            append("命令在 ${waitSeconds}s 内未结束，已自动转入后台继续运行（未终止）：process_id=${snapshot.id}。")
        } else {
            val kind = if (snapshot.isDaemon) "常驻后台服务" else "后台进程"
            append("已启动$kind：process_id=${snapshot.id}。")
        }
        append("日志：jobs/${snapshot.id}.log。")
        append(if (notify) "结束或失败后会自动通知。" else "本会话静默运行，结束后不自动通知。")
        if (notify && notifyAfterSeconds != null) {
            append("若运行满 ${notifyAfterSeconds}s 仍未结束，将自动附带尾部日志提醒一次。")
        }
        if (isAndroidDaemon) {
            append("\n提示：Android 端不受系统长期保活保护，应用退后台或重启后常驻进程可能被系统回收。")
        }
        val preview = tailPreview.trimEnd()
        if (preview.isNotEmpty()) {
            append("\n\n当前最新输出预览：\n")
            append(preview)
        }
        append(
            "\n\n运行中可随时用 workenv_process(action=\"read\", process_id=\"${snapshot.id}\") 实时读日志，" +
                "用 action=\"input\" 发送 stdin/Ctrl+C，或用 action=\"stop\" 终止。",
        )
    }

    fun list(items: List<ManagedProcessSnapshot>): String {
        if (items.isEmpty()) return "当前会话没有终端进程记录。"
        return buildString {
            append("当前会话终端进程（${items.size} 条）：")
            for (p in items) {
                append('\n')
                append("- ${p.id} · ${stateWord(p.state)}")
                if (p.isDaemon) append(" [daemon]")
                p.exit?.let { append(" · exit=$it") }
                append(" · 用时 ${formatElapsed(p.elapsedMs)}")
                append(" · 日志 ${ProcessLogReader.formatBytes(p.logBytes)}")
                append(" · ${p.command.replace('\n', ' ').take(80)}")
            }
        }
    }

    fun readOutput(snapshot: ManagedProcessSnapshot, slice: ProcessLogReader.LogSlice, tailMode: Boolean): String = buildString {
        append("[${snapshot.id} · ${stateWord(snapshot.state)}")
        snapshot.exit?.let { append(" · exit=$it") }
        append(" · offset=${slice.startOffset}..${slice.nextOffset}/${slice.totalBytes} bytes")
        if (tailMode) append(" · tail")
        append("]\n")
        val body = slice.text
        append(if (body.isEmpty()) NO_OUTPUT else body)
        append('\n')
        when {
            snapshot.state == ProcessState.RUNNING && slice.hasMore ->
                append("（进程仍在运行；还有更多输出，下次传 offset=${slice.nextOffset} 续读）")
            snapshot.state == ProcessState.RUNNING ->
                append("（进程仍在运行，已读到当前末尾；稍后可传 offset=${slice.nextOffset} 读新增输出或等完成通知）")
            slice.hasMore ->
                append("（进程已结束；下次传 offset=${slice.nextOffset} 续读，完整日志 jobs/${snapshot.id}.log）")
            else ->
                append("（进程已结束，已到日志末尾；共 ${slice.totalBytes} 字节，日志 jobs/${snapshot.id}.log）")
        }
    }

    fun stopResult(snapshot: ManagedProcessSnapshot, wasRunning: Boolean): String =
        if (wasRunning) {
            "已终止进程 ${snapshot.id}（日志保留在 jobs/${snapshot.id}.log，可用 workenv_process(action=\"read\") 查看已产出内容）。"
        } else {
            "进程 ${snapshot.id} 已处于终态（${stateWord(snapshot.state)}），无需重复停止。"
        }

    fun settledFinished(snapshot: ManagedProcessSnapshot): String =
        "【终端进程完成】${snapshot.id} · exit=${snapshot.exit} · 用时 ${formatElapsed(snapshot.elapsedMs)}\n" +
            "日志 jobs/${snapshot.id}.log（${ProcessLogReader.formatBytes(snapshot.logBytes)}），" +
            "用 workenv_process(action=\"read\", process_id=\"${snapshot.id}\") 读取。"

    fun settledFailed(snapshot: ManagedProcessSnapshot): String =
        "【终端进程失败】${snapshot.id} · ${snapshot.error ?: "未知原因"} · 用时 ${formatElapsed(snapshot.elapsedMs)}\n" +
            "日志 jobs/${snapshot.id}.log（${ProcessLogReader.formatBytes(snapshot.logBytes)}），" +
            "用 workenv_process(action=\"read\", process_id=\"${snapshot.id}\") 读取。"

    fun stillRunningReminder(snapshot: ManagedProcessSnapshot, tailPreview: String): String = buildString {
        append("【终端进程仍在运行】${snapshot.id} · 已运行 ${formatElapsed(snapshot.elapsedMs)}")
        append(" · 日志 ${ProcessLogReader.formatBytes(snapshot.logBytes)}")
        append("\n命令：${snapshot.command.replace('\n', ' ').take(100)}")
        val preview = tailPreview.trimEnd()
        if (preview.isNotEmpty()) {
            append("\n最新尾部输出：\n")
            append(preview)
        } else {
            append("\n最新尾部输出：$NO_OUTPUT")
        }
        append(
            "\n\n若在等待交互确认可用 workenv_process(action=\"input\", process_id=\"${snapshot.id}\") 输入，" +
                "若卡死可用 action=\"stop\" 终止，否则继续等待完成通知。",
        )
    }

    private fun stateWord(state: ProcessState): String = when (state) {
        ProcessState.RUNNING -> "running"
        ProcessState.FINISHED -> "finished"
        ProcessState.FAILED -> "failed"
        ProcessState.CANCELLED -> "cancelled"
    }

    internal fun formatElapsed(ms: Long): String {
        val seconds = ms / 1000.0
        return when {
            seconds < 1.0 -> "<1 秒"
            seconds < 60.0 -> "${(seconds * 10).toLong() / 10.0} 秒"
            else -> "${seconds.toInt() / 60} 分 ${seconds.toInt() % 60} 秒"
        }
    }
}
