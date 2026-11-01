package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolApprovalDecision
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.domain.tool.ToolApprovalRequest
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.workenv.linuxenv.BackgroundJob
import com.mine.minechat.core.workenv.linuxenv.BackgroundJobState
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/**
 * 后台作业三件套（工具异步 T1，方案 §1 D3）：
 * `workenv_bg_run`（审批后启动即回 jobId）→ `workenv_bg_status`（查态）→ `workenv_bg_output`（读输出，offset 增量）。
 * 审批 = 同一 [ToolApprovalGate]（与 workenv_shell 同口径：挂起点内嵌 invoke，拒绝 = 不启动）；
 * 执行 = ShellExecutor（proot 容器、128KB 输出帽、会话优先）；输出完成时落 `files/bg/<id>.log`（v1）。
 */
class WorkEnvBgRunTool(
    private val ctx: WorkEnvToolContext,
    private val gate: ToolApprovalGate,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "在 Linux 环境里**后台**执行一条命令：立即返回 jobId，不阻塞当前对话；" +
            "之后用 workenv_bg_status 查状态、workenv_bg_output 读输出（输出落 bg/<jobId>.log）。" +
            "适合长命令（构建/下载/大数据处理）。默认 1800 秒超时（上限 7200），到时限自动终止。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("command", prop("shell 命令文本，如：make -j8 > build.log 2>&1"))
                    put("cwd", prop("工作目录：容器内绝对路径，或相对 /workspace 的路径；缺省 /workspace"))
                    put(
                        "timeout_seconds",
                        prop("超时秒数（$TIMEOUT_MIN_SECONDS..$TIMEOUT_MAX_SECONDS），缺省 $DEFAULT_TIMEOUT_SECONDS", type = "integer"),
                    )
                },
            )
            put("required", buildJsonArray { add("command") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = ctx.run {
        when (val root = ctx.resolveRoot()) {
            is WorkEnvToolContext.Root.Err -> root.content
            is WorkEnvToolContext.Root.Ok -> {
                val command = str(arguments, "command") ?: return@run err("缺少命令参数 command。")
                val timeout = arguments["timeout_seconds"]?.jsonPrimitive?.intOrNull
                    ?.coerceIn(TIMEOUT_MIN_SECONDS, TIMEOUT_MAX_SECONDS) ?: DEFAULT_TIMEOUT_SECONDS
                val decision = gate.awaitApproval(
                    ToolApprovalRequest(
                        id = UUID.randomUUID().toString(),
                        envId = root.envId,
                        toolName = TOOL_NAME,
                        displayText = "后台执行：$command",
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                if (decision == ToolApprovalDecision.DENY) return@run err(ShellResultText.DENIED)
                val job = ctx.engine.bgJobs.start(
                    envId = root.envId,
                    command = command,
                    outputFile = { id ->
                        // 后台日志永远落工作区私有目录（外部工作根可能是 /sdcard，不该往用户存储写日志）
                        val logRoot = ctx.engine.store.filesDirFor(root.envId) ?: root.dir
                        File(logRoot, "bg/$id.log")
                    },
                ) {
                    // 独立通道（v1.1 硬约束）：不占会话锁、不建常驻会话 ⇒ 天然不被 TTL 收割
                    ctx.engine.shell.executeDetached(
                        envId = root.envId,
                        command = command,
                        cwd = str(arguments, "cwd") ?: "",
                        timeoutMs = timeout * 1000L,
                    )
                }
                plain(BgResultText.started(job))
            }
        }
    }

    private fun prop(description: String, type: String = "string") = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    companion object {
        const val TOOL_NAME = "workenv_bg_run"
        const val TIMEOUT_MIN_SECONDS = 60
        const val TIMEOUT_MAX_SECONDS = 7_200
        const val DEFAULT_TIMEOUT_SECONDS = 1_800
    }
}

/** `workenv_bg_status`：按 jobId 查状态（running / finished / failed）。 */
class WorkEnvBgStatusTool(private val ctx: WorkEnvToolContext) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "查询后台作业状态（running / finished / failed）。进程重启后作业会失联（可读错误）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject { put("job_id", prop("workenv_bg_run 返回的 jobId，如 bg-1a2b3c4d")) },
            )
            put("required", buildJsonArray { add("job_id") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = ctx.run {
        val id = str(arguments, "job_id") ?: return@run err("缺少参数 job_id。")
        val job = ctx.engine.bgJobs.find(id)
            ?: return@run err("未找到作业 $id（进程重启后后台作业会丢失，请重新启动）。")
        plain(BgResultText.status(job))
    }

    companion object {
        const val TOOL_NAME = "workenv_bg_status"
    }

    private fun prop(description: String) = buildJsonObject {
        put("type", "string")
        put("description", description)
    }
}

/** `workenv_bg_output`：读作业输出（完成前为空；完成后按 offset 增量读，单次 ≤20K 字符）。 */
class WorkEnvBgOutputTool(private val ctx: WorkEnvToolContext) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "读取后台作业的输出（offset 增量读）。作业完成前无输出；" +
            "完成后输出落 bg/<jobId>.log（也可用 workenv_read_file 直接读该文件）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("job_id", prop("workenv_bg_run 返回的 jobId"))
                    put("offset", prop("从第几个字符开始读（缺省 0；上次返回的 offset 接续用）", type = "integer"))
                },
            )
            put("required", buildJsonArray { add("job_id") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = ctx.run {
        val id = str(arguments, "job_id") ?: return@run err("缺少参数 job_id。")
        val offset = arguments["offset"]?.jsonPrimitive?.intOrNull ?: 0
        val job = ctx.engine.bgJobs.find(id)
            ?: return@run err("未找到作业 $id（进程重启后后台作业会丢失，请重新启动）。")
        plain(BgResultText.output(job, offset))
    }

    companion object {
        const val TOOL_NAME = "workenv_bg_output"
    }

    private fun prop(description: String, type: String = "string") = buildJsonObject {
        put("type", type)
        put("description", description)
    }
}

/** `workenv_bg_cancel`：取消运行中的作业（v1.1 补，对齐 DSH job_kill；已结束 = 幂等回当前状态）。 */
class WorkEnvBgCancelTool(private val ctx: WorkEnvToolContext) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "取消一个运行中的后台作业（状态转 cancelled）。作业已结束时幂等：只告知当前状态。" +
            "进程重启后作业会失联（可读错误）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject { put("job_id", prop("workenv_bg_run 返回的 jobId")) },
            )
            put("required", buildJsonArray { add("job_id") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = ctx.run {
        val id = str(arguments, "job_id") ?: return@run err("缺少参数 job_id。")
        val job = ctx.engine.bgJobs.cancel(id)
            ?: return@run err("未找到作业 $id（进程重启后后台作业会丢失）。")
        plain(BgResultText.cancelResult(job))
    }

    companion object {
        const val TOOL_NAME = "workenv_bg_cancel"
    }

    private fun prop(description: String) = buildJsonObject {
        put("type", "string")
        put("description", description)
    }
}

/** 三件套文案拼装（纯函数，JVM 单测直钉；对齐 [ShellResultText] 先例）。 */
internal object BgResultText {
    const val RUNNING_NO_OUTPUT = "作业运行中，暂无输出（完成后输出落 bg/<id>.log）"
    const val SLICE_MAX_CHARS = 20_000

    fun started(job: BackgroundJob): String =
        "已启动后台作业 jobId=${job.id}（输出将落 bg/${job.id}.log；用 workenv_bg_status 查状态，workenv_bg_output 读输出）"

    fun status(job: BackgroundJob): String = when (job.state) {
        BackgroundJobState.RUNNING -> "running · 已运行 ${formatElapsed(job.elapsedMs)} · 输出落 bg/${job.id}.log"
        BackgroundJobState.FINISHED ->
            "finished · exit=${job.exit} · 用时 ${formatElapsed(job.elapsedMs)} · 输出落 bg/${job.id}.log" +
                if (job.truncated) "（超 128KB 已截断）" else ""
        BackgroundJobState.FAILED ->
            "failed · ${job.error ?: "未知原因"} · 用时 ${formatElapsed(job.elapsedMs)} · 输出落 bg/${job.id}.log"
        BackgroundJobState.CANCELLED ->
            "cancelled · 已取消 · 用时 ${formatElapsed(job.elapsedMs)}"
    }

    /** cancel 工具的回话（RUNNING = 取消请求已发；终态 = 幂等「无需取消」）。 */
    fun cancelResult(job: BackgroundJob): String = when (job.state) {
        BackgroundJobState.RUNNING -> "已请求取消作业 ${job.id}（进程内终止；可用 workenv_bg_status 确认）"
        else -> "作业 ${job.id} 已结束（${stateWord(job.state)}），无需取消"
    }

    private fun stateWord(state: BackgroundJobState): String = when (state) {
        BackgroundJobState.RUNNING -> "running"
        BackgroundJobState.FINISHED -> "finished"
        BackgroundJobState.FAILED -> "failed"
        BackgroundJobState.CANCELLED -> "cancelled"
    }

    fun output(job: BackgroundJob, offset: Int): String {
        if (job.state == BackgroundJobState.RUNNING) return "作业运行中，暂无输出（完成后输出落 bg/${job.id}.log）"
        val text = runCatching { job.outputFile.readText() }.getOrDefault("")
        val from = offset.coerceIn(0, text.length)
        val to = minOf(text.length, from + SLICE_MAX_CHARS)
        val slice = text.substring(from, to)
        return buildString {
            append("[offset=$from]")
            append('\n')
            append(if (slice.isEmpty()) "（无输出）" else slice)
            append('\n')
            append(
                if (to >= text.length) "（输出共 ${text.length} 字符；已到末尾；完整文件 = bg/${job.id}.log）"
                else "（输出共 ${text.length} 字符；下次从 offset=$to 继续；完整文件 = bg/${job.id}.log）",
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
