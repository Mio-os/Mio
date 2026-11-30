package com.mine.mio.core.flow

import com.mine.mio.core.domain.harness.ServiceKey
import com.mine.mio.core.domain.repository.FlowExecutionRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.FlowExecutionStatus
import com.mine.mio.core.model.FlowInfoTask
import com.mine.mio.core.model.FlowNode
import com.mine.mio.core.model.FlowTaskExecution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class FlowExecutionConfig(
    val infoTaskTimeoutMs: Long = 300_000L,
    val infoTaskMaxSteps: Int = 16,
) {
    companion object {
        val SERVICE_KEY: ServiceKey<FlowExecutionConfig> = ServiceKey("flow.execution_config")
    }
}

data class FlowInfoOutput(
    val text: String,
    val details: String = "",
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val parts: List<ChatMessagePart> = emptyList(),
)

fun interface FlowInfoRunner {
    suspend fun run(task: FlowInfoTask, history: List<ChatMessage>, input: String, executionId: String): FlowInfoOutput
}

// 父 run 内的结构化并发：不向 Kernel 重新 submit，不领取父 inbox，不向父 listener 发子终局。
class ParallelInfoStage(
    private val runId: String,
    private val repository: FlowExecutionRepository,
    private val runner: FlowInfoRunner,
    private val incompleteParts: (String) -> List<ChatMessagePart> = { emptyList() },
    private val executionConfig: FlowExecutionConfig = FlowExecutionConfig(),
) {
    suspend fun execute(node: FlowNode, history: List<ChatMessage>, input: String): List<FlowTaskExecution> {
        val gate = Semaphore(node.parallelism)
        val tasks = node.parallelTasks.map { task ->
            val taskInput = "原始输入：\n$input\n\n提取任务：\n${task.instruction}"
            task to FlowTaskExecution("$runId/${node.id}/${task.id}", node.id, task.name, taskInput,
                status = FlowExecutionStatus.QUEUED)
        }
        tasks.forEach { repository.task(runId, it.second) }
        val results = supervisorScope {
            tasks.map { (task, queued) ->
                async {
                    var record = queued
                    try {
                        gate.withPermit {
                            record = queued.copy(status = FlowExecutionStatus.RUNNING)
                            repository.task(runId, record)
                            val output = withTimeout(executionConfig.infoTaskTimeoutMs) {
                                runner.run(task, history, record.input, record.id)
                            }
                            check(output.text.isNotBlank()) { "子任务没有返回可供注入的文本" }
                            record = record.copy(status = FlowExecutionStatus.SUCCEEDED, output = output.text,
                                details = output.details, inputTokens = output.inputTokens, outputTokens = output.outputTokens,
                                parts = output.parts)
                            repository.task(runId, record)
                        }
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        val minutes = (executionConfig.infoTaskTimeoutMs / 60_000L).coerceAtLeast(1L)
                        record = record.copy(status = FlowExecutionStatus.FAILED, error = "信息提取超过 $minutes 分钟", parts = incompleteParts(record.id))
                        withContext(NonCancellable) { repository.task(runId, record) }
                    } catch (e: CancellationException) {
                        withContext(NonCancellable) {
                            repository.task(runId, record.copy(status = FlowExecutionStatus.CANCELLED, parts = incompleteParts(record.id)))
                        }
                        throw e
                    } catch (e: Exception) {
                        record = record.copy(status = FlowExecutionStatus.FAILED, error = e.message ?: e.javaClass.simpleName, parts = incompleteParts(record.id))
                        repository.task(runId, record)
                    }
                    record
                }
            }.awaitAll()
        }
        val failed = results.filter { it.status != FlowExecutionStatus.SUCCEEDED }
        if (failed.isNotEmpty()) throw FlowExecutionException(
            "并行信息节点「${node.name}」未完成：${failed.joinToString { "${it.name}：${it.error}" }}；已保留其他结果，主请求未发出"
        )
        return results // awaitAll 保持配置顺序，与网络完成顺序无关。
    }
}

// 同组结果全部按配置顺序合并，消息角色与历史位置由主节点上下文装配负责。
fun formatInfoResults(results: List<FlowTaskExecution>): String =
    "【并行信息提取结果】\n" + results.joinToString("\n\n") { "【${it.name}】\n${it.output}" }
