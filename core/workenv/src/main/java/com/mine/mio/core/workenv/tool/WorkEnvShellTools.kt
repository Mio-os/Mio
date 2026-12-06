package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.JobArtifact
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.env.ShellTarget
import com.mine.mio.core.workenv.linuxenv.ShellExecutor
import com.mine.mio.core.workenv.linuxenv.ShellResult
import com.mine.mio.core.workenv.process.ManagedProcessSnapshot
import com.mine.mio.core.workenv.process.ProcessLauncher
import com.mine.mio.core.workenv.process.ProcessStartOutcome
import com.mine.mio.core.workenv.process.ProcessState
import com.mine.mio.core.workenv.process.SleepCommandGuard
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.bool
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

// workenv_shell：统一同步/后台/常驻命令启动原语（原生与容器双轨）。
// 前台 wait_seconds 内结束直接同步返回；未结束不杀进程自动晋升后台并返回 process_id 与实时尾部预览。
class WorkEnvShellTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = ToolAccess.SHELL,
        description = ctx.engine.defaultDescriptor().shellToolSummary,
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("command", prop("shell 命令文本"))
                    put("description", prop("这条命令要干什么的简短说明（≤60 字，审批卡展示用）"))
                    put("cwd", prop("工作目录：环境内绝对路径或相对会话工作目录的路径，省略时使用会话工作目录"))
                    put(
                        "target",
                        buildJsonObject {
                            put("type", "string")
                            val wires = ctx.engine.shellRouter.supportedTargetWires()
                            put("enum", buildJsonArray { wires.forEach { add(it) } })
                            val extraHint = buildString {
                                if ("container" in wires) append(" / container（强制容器环境）")
                                if ("adb" in wires) append(" / adb（Shizuku uid=2000）")
                                if ("root" in wires) append(" / root（超级用户 uid=0）")
                            }
                            put("description", "执行目标：auto（缺省自动分流）/ native（强制宿主机原生）$extraHint")
                        },
                    )
                    put(
                        "wait_seconds",
                        prop(
                            "前台等待秒数（$WAIT_MIN_SECONDS..$WAIT_MAX_SECONDS，缺省 $DEFAULT_WAIT_SECONDS）；超时不杀进程，自动转后台继续运行",
                            type = "integer",
                        ),
                    )
                    put("run_in_background", prop("true = 立即转入后台并返回 process_id（缺省 false）", type = "boolean"))
                    put("is_daemon", prop("true = 长期常驻服务（隐含后台运行，不设后台硬超时；缺省 false）", type = "boolean"))
                    put(
                        "timeout_seconds",
                        prop(
                            "非 daemon 后台硬超时秒数（$BG_TIMEOUT_MIN_SECONDS..$BG_TIMEOUT_MAX_SECONDS，缺省 $DEFAULT_BG_TIMEOUT_SECONDS）",
                            type = "integer",
                        ),
                    )
                    put(
                        "notify_after_seconds",
                        prop(
                            "可选：进程转入后台且运行满 N 秒（$NOTIFY_MIN_SECONDS..$NOTIFY_MAX_SECONDS）仍未结束时，自动附带最新尾部日志唤醒提醒一次，便于发现交互卡住而无需轮询",
                            type = "integer",
                        ),
                    )
                },
            )
            put("required", buildJsonArray { add("command") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
        approval = ToolApprovalPolicy.ASK,
        timeoutMs = 0L,
    )

    override fun approvalDisplay(arguments: JsonObject): String {
        val command = str(arguments, "command") ?: TOOL_NAME
        val description = str(arguments, "description")?.take(60)
        val detail = if (description == null) command else "$description：$command"
        val requested = ShellTarget.parse(str(arguments, "target")) ?: ShellTarget.AUTO
        val envPrefix = ctx.engine.shellRouter.approvalLabel(requested)
        val modeTag = when {
            bool(arguments, "is_daemon") -> "常驻服务 · "
            bool(arguments, "run_in_background") -> "后台执行 · "
            else -> ""
        }
        return "$modeTag$envPrefix\n$detail"
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent = ctx.run {
        when (val root = ctx.resolveRoot(call, shell = true)) {
            is WorkEnvToolContext.Root.Err -> root.content
            is WorkEnvToolContext.Root.Ok -> execute(root, arguments, call)
        }
    }

    private suspend fun execute(
        root: WorkEnvToolContext.Root.Ok,
        arguments: JsonObject,
        call: ToolCallContext,
    ): ToolResultContent {
        val command = str(arguments, "command") ?: return err("缺少命令参数 command。")
        val target = ShellTarget.parse(str(arguments, "target"))
            ?: return err("target 只认 ${ctx.engine.shellRouter.supportedTargetWires().joinToString(" / ")}。")
        val isDaemon = bool(arguments, "is_daemon")
        val runInBackground = isDaemon || bool(arguments, "run_in_background")
        SleepCommandGuard.blockReason(command, runInBackground)?.let { return err(it) }

        val waitSeconds = (arguments["wait_seconds"]?.jsonPrimitive?.intOrNull ?: DEFAULT_WAIT_SECONDS)
            .coerceIn(WAIT_MIN_SECONDS, WAIT_MAX_SECONDS)
        val bgTimeoutSeconds = (arguments["timeout_seconds"]?.jsonPrimitive?.intOrNull ?: DEFAULT_BG_TIMEOUT_SECONDS)
            .coerceIn(BG_TIMEOUT_MIN_SECONDS, BG_TIMEOUT_MAX_SECONDS)
        val notifyAfterSeconds = arguments["notify_after_seconds"]?.jsonPrimitive?.intOrNull
            ?.coerceIn(NOTIFY_MIN_SECONDS, NOTIFY_MAX_SECONDS)
        val (resolvedCwd, resolvedCwdFile) = root.shellCwdResolved(str(arguments, "cwd"))
        val request = ShellExecRequest(
            envId = root.envId,
            command = command,
            cwd = resolvedCwd,
            cwdFile = resolvedCwdFile,
            timeoutMs = waitSeconds * 1_000L,
            workspaceDir = root.dir,
            externalDir = root.external,
            skillsDir = ctx.engine.skillsDir,
            allowHostDirect = root.kind == WorkEnvKind.HOST_DIRECT,
            target = target,
        )

        val launchSpec = ctx.engine.shellRouter.prepareLaunch(request)
        if (launchSpec == null) {
            // 兼容未实现 prepareLaunch 的自定义测试 ShellBackend
            val result = ctx.engine.shellBackend.execute(request)
            return if (result.timedOut) {
                err(ShellResultText.timeout(waitSeconds, result))
            } else {
                plain(ShellResultText.success(result))
            }
        }

        val events = ctx.events
        val sessionId = call.sessionId
        val shouldNotify = events != null && sessionId.isNotBlank() && !call.context.silentBackgroundJobs
        val onSettled: (suspend (ManagedProcessSnapshot) -> Unit)? =
            if (events == null || sessionId.isBlank()) null else { snap ->
                settlementEvent(snap, sessionId)?.let { event ->
                    events.submit(
                        event.copy(
                            workspaceBindingId = root.environment.bindingId,
                            context = call.context.continuation(),
                            notify = !call.context.silentBackgroundJobs,
                            jobKind = JobKind.SHELL,
                            artifacts = listOf(JobArtifact("log", "jobs/${snap.id}.log", "终端日志")),
                        ),
                    )
                }
            }

        val onProgressReminder: (suspend (ManagedProcessSnapshot, String) -> Unit)? =
            if (events == null || sessionId.isBlank() || notifyAfterSeconds == null) null else { snap, tail ->
                events.submit(
                    AgentEvent(
                        jobId = snap.id,
                        sessionId = sessionId,
                        kind = AgentEvent.Kind.PROGRESS,
                        text = ProcessResultText.stillRunningReminder(snap, tail),
                        workspaceBindingId = root.environment.bindingId,
                        context = call.context.continuation(),
                        notify = !call.context.silentBackgroundJobs,
                        jobKind = JobKind.SHELL,
                        artifacts = listOf(JobArtifact("log", "jobs/${snap.id}.log", "终端日志")),
                    ),
                )
            }

        val outcome = ctx.engine.processes.launch(
            envId = root.envId,
            sessionId = sessionId,
            workspaceBindingId = root.environment.bindingId,
            command = command,
            cwd = resolvedCwd,
            mode = launchSpec.mode,
            runInBackground = runInBackground,
            isDaemon = isDaemon,
            waitMs = waitSeconds * 1_000L,
            backgroundTimeoutMs = bgTimeoutSeconds * 1_000L,
            notifyAfterMs = notifyAfterSeconds?.let { it * 1_000L },
            onBackgroundSettled = onSettled,
            onProgressReminder = onProgressReminder,
        ) { logFile ->
            ProcessLauncher.start(launchSpec, logFile, ctx.engine.ptyProvider)
        }

        return when (outcome) {
            is ProcessStartOutcome.Completed -> plain(ProcessResultText.completed(outcome.snapshot, outcome.summary))
            is ProcessStartOutcome.Backgrounded -> plain(
                ProcessResultText.backgrounded(
                    snapshot = outcome.snapshot,
                    promotedFromTimeout = outcome.promotedFromTimeout,
                    waitSeconds = waitSeconds,
                    tailPreview = outcome.tailPreview,
                    notify = shouldNotify,
                    isAndroidDaemon = isDaemon && ctx.engine.platformProfile.osName.equals("Android", ignoreCase = true),
                    notifyAfterSeconds = notifyAfterSeconds,
                ),
            )
        }
    }

    private fun prop(description: String, type: String = "string") = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    companion object {
        const val TOOL_NAME = "workenv_shell"
        const val WAIT_MIN_SECONDS = 1
        const val WAIT_MAX_SECONDS = 300
        const val DEFAULT_WAIT_SECONDS = ShellExecutor.DEFAULT_TIMEOUT_SECONDS
        const val BG_TIMEOUT_MIN_SECONDS = 60
        const val BG_TIMEOUT_MAX_SECONDS = 7_200
        const val DEFAULT_BG_TIMEOUT_SECONDS = 1_800
        const val NOTIFY_MIN_SECONDS = 10
        const val NOTIFY_MAX_SECONDS = 3_600

        // 终态 → 后台完成事件映射：FINISHED/FAILED 投事件，CANCELLED/RUNNING 不投
        internal fun settlementEvent(snapshot: ManagedProcessSnapshot, sessionId: String): AgentEvent? =
            when (snapshot.state) {
                ProcessState.FINISHED ->
                    AgentEvent(snapshot.id, sessionId, AgentEvent.Kind.FINISHED, ProcessResultText.settledFinished(snapshot))
                ProcessState.FAILED ->
                    AgentEvent(snapshot.id, sessionId, AgentEvent.Kind.FAILED, ProcessResultText.settledFailed(snapshot))
                else -> null
            }
    }
}

// 兼容纯单发路径结果文本拼装（纯函数）：结果行 = `exit=<n> · <ms>ms · mode=<mode>` + 合流输出
internal object ShellResultText {
    const val DENIED = "用户拒绝了该命令"
    const val TRUNCATED_NOTE = "输出超 128KB 已截断（仅保留开头）"
    const val NO_OUTPUT = "（无输出）"

    fun success(result: ShellResult): String {
        val body = result.output.trimEnd()
        return if (body.isEmpty()) "${head(result)}\n$NO_OUTPUT" else "${head(result)}\n$body"
    }

    fun timeout(timeoutSeconds: Int, result: ShellResult): String {
        val text = "命令超时（${timeoutSeconds}s）已终止"
        val body = result.output.trimEnd()
        return if (body.isEmpty()) text else "$text，超时前已产出：\n$body"
    }

    private fun head(result: ShellResult) =
        "exit=${result.exit} · ${result.elapsedMs}ms · mode=${result.mode}" +
            if (result.truncated) " · $TRUNCATED_NOTE" else ""
}
