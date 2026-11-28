package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.env.ShellTarget
import com.mine.mio.core.workenv.linuxenv.BackgroundJob
import com.mine.mio.core.workenv.linuxenv.BackgroundJobState
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 后台作业三件套：bg_run（审批后启动即回 jobId）→ bg_status（查态）→ bg_output（offset 增量读输出）。
// 审批由分发管道统一（approval = ASK）；执行走 ShellExecutor；输出完成时落 应用私有 jobs 目录。
// 终态事件：bg_run 作业结束时经 BackgroundResultSink 提交完成/失败事件（运行时归并后拉起一轮，
// 模型下一轮可见「活干完了」）；CANCELLED 不投（取消者已知——工具结果/后台中心面板）。
class WorkEnvBgRunTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = ctx.engine.defaultDescriptor().bgToolSummary,
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("command", prop("shell 命令文本，如：make -j8 > build.log 2>&1"))
                    put("cwd", prop("工作目录：环境内绝对路径或相对会话工作目录的路径，省略时使用会话工作目录"))
                    put(
                        "target",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("auto"); add("native"); add("container") })
                            put("description", "执行目标：auto（缺省自动分流）/ native（强制宿主机原生）/ container（强制容器环境）")
                        },
                    )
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
        approval = ToolApprovalPolicy.ASK,
    )

    override fun approvalDisplay(arguments: JsonObject): String {
        val requested = ShellTarget.parse(str(arguments, "target")) ?: ShellTarget.AUTO
        val header = ctx.engine.shellRouter.approvalLabel(requested)
        return "后台执行（$header）：\n${str(arguments, "command") ?: TOOL_NAME}"
    }

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = ctx.run {
        when (val root = ctx.resolveRoot(call, shell = true)) {
            is WorkEnvToolContext.Root.Err -> root.content
            is WorkEnvToolContext.Root.Ok -> {
                val command = str(arguments, "command") ?: return@run err("缺少命令参数 command。")
                val target = ShellTarget.parse(str(arguments, "target"))
                    ?: return@run err("target 只认 auto / native / container。")
                val timeout = arguments["timeout_seconds"]?.jsonPrimitive?.intOrNull
                    ?.coerceIn(TIMEOUT_MIN_SECONDS, TIMEOUT_MAX_SECONDS) ?: DEFAULT_TIMEOUT_SECONDS
                // 完成事件守卫（唯一一道，设在此入口）：无总线或无会话身份 = 不投事件，作业照常跑
                val events = ctx.events
                val sessionId = call.sessionId
                val onSettled: (suspend (BackgroundJob) -> Unit)? =
                    if (events == null || sessionId.isBlank()) null else { job ->
                        settlementEvent(job, sessionId)?.let {
                            events.submit(
                                it.copy(
                                    workspaceBindingId = root.environment.bindingId,
                                    context = call.context.continuation(),
                                    notify = !call.context.silentBackgroundJobs,
                                    jobKind = com.mine.mio.core.domain.tool.JobKind.SHELL,
                                    artifacts = listOf(com.mine.mio.core.domain.tool.JobArtifact("log", "jobs/${job.id}.log", "命令日志")),
                                ),
                            )
                        }
                    }
                val (resolvedCwd, resolvedCwdFile) = root.shellCwdResolved(str(arguments, "cwd"))
                val job = ctx.engine.bgJobs.start(
                    envId = root.envId,
                    sessionId = call.sessionId,
                    command = command,
                    outputFile = { id -> ctx.engine.jobsDir.resolve("$id.log") },
                    onSettled = onSettled,
                ) {
                    // 独立通道：按当前执行环境后端分流，不占常驻会话锁
                    ctx.engine.shellBackend.execute(
                        ShellExecRequest(
                            envId = root.envId,
                            command = command,
                            cwd = resolvedCwd,
                            cwdFile = resolvedCwdFile,
                            timeoutMs = timeout * 1000L,
                            workspaceDir = root.dir,
                            externalDir = root.external,
                            skillsDir = ctx.engine.skillsDir,
                            allowHostDirect = root.kind == WorkEnvKind.HOST_DIRECT,
                            target = target,
                        ),
                    )
                }
                plain(BgResultText.started(job, notify = onSettled != null && !call.context.silentBackgroundJobs))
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

        // 终态 → 完成事件映射（纯函数直钉单测）：FINISHED/FAILED 投事件，CANCELLED/RUNNING 不投
        internal fun settlementEvent(job: BackgroundJob, sessionId: String): AgentEvent? =
            when (job.state) {
                BackgroundJobState.FINISHED ->
                    AgentEvent(job.id, sessionId, AgentEvent.Kind.FINISHED, BgResultText.settledFinished(job))
                BackgroundJobState.FAILED ->
                    AgentEvent(job.id, sessionId, AgentEvent.Kind.FAILED, BgResultText.settledFailed(job))
                else -> null
            }
    }
}

// workenv_bg_status：按 jobId 查询四种作业状态。
class WorkEnvBgStatusTool(private val ctx: WorkEnvToolContext) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "按需查询后台作业状态（running / finished / failed / cancelled），不要反复调用。进程重启后作业会失联。",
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

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = ctx.run {
        val id = str(arguments, "job_id") ?: return@run err("缺少参数 job_id。")
        val job = ctx.engine.bgJobs.find(id)?.takeIf { it.sessionId == call.sessionId }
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

// workenv_bg_output：读作业输出（完成前为空；完成后按 offset 增量读，单次 ≤20K 字符）
class WorkEnvBgOutputTool(private val ctx: WorkEnvToolContext) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "读取后台作业的输出（offset 增量读）。作业完成前无输出；" +
            "输出由应用保存在私有 jobs 目录。",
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

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = ctx.run {
        val id = str(arguments, "job_id") ?: return@run err("缺少参数 job_id。")
        val offset = arguments["offset"]?.jsonPrimitive?.intOrNull ?: 0
        val job = ctx.engine.bgJobs.find(id)?.takeIf { it.sessionId == call.sessionId }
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

// workenv_bg_cancel：取消运行中的作业（已结束 = 幂等回当前状态）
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

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = ctx.run {
        val id = str(arguments, "job_id") ?: return@run err("缺少参数 job_id。")
        val job = ctx.engine.bgJobs.find(id)?.takeIf { it.sessionId == call.sessionId }?.let { ctx.engine.bgJobs.cancel(it.id) }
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

