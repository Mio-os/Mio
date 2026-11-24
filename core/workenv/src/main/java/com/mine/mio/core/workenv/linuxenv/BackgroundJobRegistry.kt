package com.mine.mio.core.workenv.linuxenv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

// 后台作业状态：RUNNING / FINISHED / FAILED / CANCELLED（cancel 或超时都落到非 RUNNING）
enum class BackgroundJobState { RUNNING, FINISHED, FAILED, CANCELLED }

// 一个后台作业的账：进程内内存态（零持久化）；输出在完成时整段落盘 filesDir/jobs/<id>.log（128KB 帽），
// 运行中输出为空，读输出须等完成。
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
    val sessionId: String = "",
) {
    internal fun readOutput(): String = try {
        outputFile.readText()
    } catch (_: IOException) {
        ""
    }

    val elapsedMs: Long get() = (finishedAt ?: System.currentTimeMillis()) - startedAt
}

// 后台作业唯一注册表：start 立即回 RUNNING、真实执行在自持作用域里跑；
// cancel 杀运行中作业（已结束幂等）；执行通道注入（不占会话锁、不被 TTL 收割）。
class BackgroundJobRegistry(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    private val jobs = ConcurrentHashMap<String, BackgroundJob>()
    private val running = ConcurrentHashMap<String, Job>()

    // UI 可见面：每次作业状态变更发布全量快照（作业量小，全量发布最简且无漂移）
    private val _snapshots = MutableStateFlow<Map<String, BackgroundJob>>(emptyMap())
    val snapshots: StateFlow<Map<String, BackgroundJob>> = _snapshots.asStateFlow()

    private fun publish() {
        _snapshots.value = jobs.toMap()
    }

    // 启动一个后台作业：execute 在注册表作用域里跑；输出完成时整段写入 outputFile。
    // onSettled = 终态回调：三种终态（FINISHED/FAILED/CANCELLED）都在状态提交并发布后带终态作业回调一次；
    // 注册表不管事件语义，发不发、发给谁由调用方决定（守卫设在调用方入口，此处不重复设防）。
    // 注意参数序：onSettled 在 execute 之前——尾随 lambda 恒绑最后一个参数（execute），既有调用点零改动。
    fun start(
        envId: String,
        command: String,
        outputFile: (jobId: String) -> File,
        onSettled: (suspend (BackgroundJob) -> Unit)? = null,
        sessionId: String = "",
        execute: suspend () -> ShellResult,
    ): BackgroundJob {
        val id = "bg-" + UUID.randomUUID().toString().take(8)
        val file = outputFile(id)
        val job = BackgroundJob(
            id = id,
            envId = envId,
            sessionId = sessionId,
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
        publish()
        val settled = AtomicBoolean(false)
        suspend fun settle(next: BackgroundJob) {
            if (!settled.compareAndSet(false, true)) return
            jobs[id] = next
            publish()
            notifySettled(onSettled, next)
        }
        val launched = scope.launch {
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
                // cancel 或作用域销毁：状态转 CANCELLED
                val cancelled = job.copy(
                    state = BackgroundJobState.CANCELLED,
                    finishedAt = now(),
                    error = "已取消",
                )
                withContext(NonCancellable) { settle(cancelled) }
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
            settle(next)
        }
        running[id] = launched
        // 协程尚未调度起跑就被取消时，协程体不会执行；兜底在完成回调里提交 CANCELLED 终态。
        launched.invokeOnCompletion { cause ->
            running.remove(id)
            if (cause != null && settled.compareAndSet(false, true)) {
                val cancelled = job.copy(
                    state = BackgroundJobState.CANCELLED,
                    finishedAt = now(),
                    error = "已取消",
                )
                jobs[id] = cancelled
                publish()
                if (onSettled != null) {
                    scope.launch { notifySettled(onSettled, cancelled) }
                }
            }
        }
        return job
    }

    // 按 id 查作业（null = 未找到/已失联）
    fun find(id: String): BackgroundJob? = jobs[id]

    // 取消运行中的作业：已结束幂等返回终态；RUNNING 的取消发 CancellationException，收尾时转 CANCELLED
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

    // 终态回调出口：回调异常不得逃逸——CANCELLED 分支尤其不能吞掉随后重抛的 CancellationException
    private suspend fun notifySettled(onSettled: (suspend (BackgroundJob) -> Unit)?, job: BackgroundJob) {
        if (onSettled == null) return
        runCatching { onSettled(job) }
    }
}
