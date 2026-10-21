package com.mine.minechat.core.workenv.linuxenv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 后台作业状态（T1 v1.1）：RUNNING / FINISHED / FAILED / CANCELLED（cancel 工具或超时都会落到非 RUNNING）。 */
enum class BackgroundJobState { RUNNING, FINISHED, FAILED, CANCELLED }

/**
 * 一个后台作业的账（v1.1 口径）：
 *  - **进程内内存态**（零持久化：进程死 = 作业失联，查 = 可读错误）；
 *  - 输出在**作业完成时**整段落盘 `files/bg/<id>.log`（受 M2 执行链 128KB 输出帽约束）——
 *    运行中输出为空，读输出须等完成；真正的实时流式 = v2（要动 M2 的执行链排水口）。
 */
data class BackgroundJob(
    val id: String,
    val envId: String,
    val command: String,
    val startedAt: Long,
    val state: BackgroundJobState,
    val exit: Int?,
    val outputFile: File,
    val error: String?,
    val finishedAt: Long?,
    val truncated: Boolean,
) {
    val elapsedMs: Long get() = (finishedAt ?: System.currentTimeMillis()) - startedAt
}

/**
 * 后台作业注册表（工具异步 T1，方案 §1 D3 v1.1）：**唯一注册表**——
 * 命令作业（bg_run）与未来的异步子代理同表登记（DSH job_output/job_kill 同款归一）。
 *
 * - `start` 立即回 [BackgroundJob]（jobId + RUNNING），真实执行在注册表自持作用域里跑
 *   （不随工具调用结束而取消）；
 * - `cancel` 杀运行中的作业（状态转 CANCELLED；已结束 = 幂等回当前状态）；
 * - 执行通道 = 调用方注入的 [execute]（通常 = ShellExecutor.executeDetached：**不占 per-env 会话锁、
 *   不被闲置 TTL 收割**——两条硬约束的结构性保证）；
 * - 时钟缝 [now] 供单测拨表（对齐 [ShellSessionManager] 先例）。
 */
class BackgroundJobRegistry(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    private val jobs = ConcurrentHashMap<String, BackgroundJob>()
    private val running = ConcurrentHashMap<String, Job>()

    /**
     * 启动一个后台作业。 [execute] 是挂起的真实执行，在注册表作用域里跑；
     * [outputFile] 由调用方给出（`files/bg/<jobId>.log`），完成时整段写入。
     */
    fun start(
        envId: String,
        command: String,
        outputFile: (jobId: String) -> File,
        execute: suspend () -> ShellResult,
    ): BackgroundJob {
        val id = "bg-" + UUID.randomUUID().toString().take(8)
        val file = outputFile(id)
        val job = BackgroundJob(
            id = id,
            envId = envId,
            command = command,
            startedAt = now(),
            state = BackgroundJobState.RUNNING,
            exit = null,
            outputFile = file,
            error = null,
            finishedAt = null,
            truncated = false,
        )
        jobs[id] = job
        running[id] = scope.launch {
            val next = try {
                val result = execute()
                writeOutput(file, result.output)
                if (result.timedOut) {
                    job.copy(
                        state = BackgroundJobState.FAILED,
                        exit = result.exit,
                        finishedAt = now(),
                        truncated = result.truncated,
                        error = "超时终止（输出为超时前已产出的部分）",
                    )
                } else {
                    job.copy(
                        state = BackgroundJobState.FINISHED,
                        exit = result.exit,
                        finishedAt = now(),
                        truncated = result.truncated,
                    )
                }
            } catch (e: CancellationException) {
                // cancel 工具 / 作用域销毁：状态转 CANCELLED（「杀进程复位」语义同款，零持久化）
                job.copy(
                    state = BackgroundJobState.CANCELLED,
                    finishedAt = now(),
                    error = "已取消",
                ).also { jobs[id] = it }
                throw e
            } catch (e: Exception) {
                job.copy(
                    state = BackgroundJobState.FAILED,
                    finishedAt = now(),
                    error = e.message ?: e.javaClass.simpleName,
                )
            } finally {
                running.remove(id)
            }
            jobs[id] = next
        }
        return job
    }

    /** 按 id 查作业（null = 未找到/进程重启后已失联）。 */
    fun find(id: String): BackgroundJob? = jobs[id]

    /**
     * 取消运行中的作业：返回「取消后」的作业（null = 未找到）。
     * 已结束的作业幂等——原样返回终态（不重复取消）；RUNNING 的取消 = 发 CancellationException，
     * 状态在作业协程收尾时转 CANCELLED。
     */
    fun cancel(id: String): BackgroundJob? {
        val job = jobs[id] ?: return null
        if (job.state != BackgroundJobState.RUNNING) return job
        running[id]?.cancel()
        return jobs[id] ?: job
    }

    private fun writeOutput(file: File, text: String) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(text)
        }
    }
}
