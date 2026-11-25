package com.mine.mio.core.workenv.tool

import com.mine.mio.core.workenv.linuxenv.BackgroundJob
import com.mine.mio.core.workenv.linuxenv.BackgroundJobState

// 后台作业工具文案拼装（纯函数；改文案先过 BgResultTextTest）
internal object BgResultText {
    const val RUNNING_NO_OUTPUT = "作业运行中，暂无输出"
    const val SLICE_MAX_CHARS = 20_000

    fun started(job: BackgroundJob, notify: Boolean): String =
        "已启动后台作业 jobId=${job.id}（应用日志 jobs/${job.id}.log）。" +
            (if (notify) "完成或失败后会自动通知。" else "本任务不会自动通知。") +
            "可以结束当前轮或继续其他任务，不要反复查询状态；结束后按需用 workenv_bg_output 读取输出。"

    fun status(job: BackgroundJob): String = when (job.state) {
        BackgroundJobState.RUNNING -> "running · 已运行 ${formatElapsed(job.elapsedMs)} · 应用日志 jobs/${job.id}.log"
        BackgroundJobState.FINISHED ->
            "finished · exit=${job.exit} · 用时 ${formatElapsed(job.elapsedMs)} · 应用日志 jobs/${job.id}.log" +
                if (job.truncated) "（超 128KB 已截断）" else ""
        BackgroundJobState.FAILED ->
            "failed · ${job.error ?: "未知原因"} · 用时 ${formatElapsed(job.elapsedMs)} · 应用日志 jobs/${job.id}.log"
        BackgroundJobState.CANCELLED ->
            "cancelled · 已取消 · 用时 ${formatElapsed(job.elapsedMs)}"
    } + "\n按需查询，不要反复调用 workenv_bg_status。"

    // cancel 工具的回话（RUNNING = 取消请求已发；终态 = 幂等「无需取消」）
    fun cancelResult(job: BackgroundJob): String = when (job.state) {
        BackgroundJobState.RUNNING -> "已请求取消作业 ${job.id}（进程内终止；可用 workenv_bg_status 确认）"
        else -> "作业 ${job.id} 已结束（${stateWord(job.state)}），无需取消"
    }

    // 完成事件文案（bg_run 终态投 AgentEvent 喂回模型的那一条）：只报状态与取货路径，不带输出体——
    // 大输出走 bg_output 分片读，事件不背（事件非真相，输出文件与 job_list 仍是兜底）
    fun settledFinished(job: BackgroundJob): String {
        val truncated = if (job.truncated) "（输出超 128KB 已截断）" else ""
        return "【后台作业完成】${job.id} · exit=${job.exit} · 用时 ${formatElapsed(job.elapsedMs)}$truncated\n" +
            "应用日志 jobs/${job.id}.log，用 workenv_bg_output(job_id=\"${job.id}\") 读取。"
    }

    fun settledFailed(job: BackgroundJob): String =
        "【后台作业失败】${job.id} · ${job.error ?: "未知原因"} · 用时 ${formatElapsed(job.elapsedMs)}\n" +
            "应用日志 jobs/${job.id}.log，用 workenv_bg_output(job_id=\"${job.id}\") 读取。"

    private fun stateWord(state: BackgroundJobState): String = when (state) {
        BackgroundJobState.RUNNING -> "running"
        BackgroundJobState.FINISHED -> "finished"
        BackgroundJobState.FAILED -> "failed"
        BackgroundJobState.CANCELLED -> "cancelled"
    }

    fun output(job: BackgroundJob, offset: Int): String {
        if (job.state == BackgroundJobState.RUNNING) return RUNNING_NO_OUTPUT
        val text = job.readOutput()
        val from = offset.coerceIn(0, text.length)
        val to = minOf(text.length, from + SLICE_MAX_CHARS)
        val slice = text.substring(from, to)
        return buildString {
            append("[offset=$from]")
            append('\n')
            append(if (slice.isEmpty()) "（无输出）" else slice)
            append('\n')
            append(
                if (to >= text.length) "（输出共 ${text.length} 字符；已到末尾；应用日志 jobs/${job.id}.log）"
                else "（输出共 ${text.length} 字符；下次从 offset=$to 继续；应用日志 jobs/${job.id}.log）",
            )
        }
    }

    private fun formatElapsed(ms: Long): String {
        val seconds = ms / 1000.0
        return when {
            seconds < 1.0 -> "<1 秒"
            seconds < 60.0 -> "${(seconds * 10).toLong() / 10.0} 秒"
            else -> "${seconds.toInt() / 60} 分 ${seconds.toInt() % 60} 秒"
        }
    }
}
