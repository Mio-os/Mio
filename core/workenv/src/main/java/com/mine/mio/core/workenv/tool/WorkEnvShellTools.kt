package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.env.ShellTarget
import com.mine.mio.core.workenv.linuxenv.ShellExecutor
import com.mine.mio.core.workenv.linuxenv.ShellResult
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

// workenv_shell：proot 容器内执行 shell 命令；审批由分发管道统一（approval = ASK）。
// 基建失败收敛为 ❌ 可读文本；非零退出码不是失败——原样回填 exit=N 供模型自纠；超时带部分输出。
class WorkEnvShellTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.mio.core.model.ToolAccess.SHELL,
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
                            put("enum", buildJsonArray { add("auto"); add("native"); add("container") })
                            put("description", "执行目标：auto（缺省自动分流）/ native（强制宿主机原生）/ container（强制容器环境）")
                        },
                    )
                    put("timeout_seconds", prop("超时秒数（$TIMEOUT_MIN_SECONDS..$TIMEOUT_MAX_SECONDS），缺省 $DEFAULT_TIMEOUT_SECONDS", type = "integer"))
                },
            )
            put("required", buildJsonArray { add("command") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
        approval = ToolApprovalPolicy.ASK,
    )

    override fun approvalDisplay(arguments: JsonObject): String {
        val command = str(arguments, "command") ?: TOOL_NAME
        val description = str(arguments, "description")?.take(60)
        val detail = if (description == null) command else "$description：$command"
        val requested = ShellTarget.parse(str(arguments, "target")) ?: ShellTarget.AUTO
        val prefix = ctx.engine.shellRouter.approvalLabel(requested)
        return "$prefix\n$detail"
    }

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = ctx.run {
        when (val root = ctx.resolveRoot(call, shell = true)) {
            is WorkEnvToolContext.Root.Err -> root.content
            is WorkEnvToolContext.Root.Ok -> execute(root, arguments)
        }
    }

    // 执行 → 结果文本（shell 执行自带 IO 调度；审批已由管道前置）
    private suspend fun execute(
        root: WorkEnvToolContext.Root.Ok,
        arguments: JsonObject,
    ): ToolResultContent {
        val command = str(arguments, "command") ?: return err("缺少命令参数 command。")
        val target = ShellTarget.parse(str(arguments, "target"))
            ?: return err("target 只认 auto / native / container。")
        val timeout = intArg(arguments)?.coerceIn(TIMEOUT_MIN_SECONDS, TIMEOUT_MAX_SECONDS)
            ?: DEFAULT_TIMEOUT_SECONDS
        val (resolvedCwd, resolvedCwdFile) = root.shellCwdResolved(str(arguments, "cwd"))
        val result = ctx.engine.shellBackend.execute(
            ShellExecRequest(
                envId = root.envId,
                command = command,
                cwd = resolvedCwd,
                cwdFile = resolvedCwdFile,
                timeoutMs = timeout * 1_000L,
                workspaceDir = root.dir,
                externalDir = root.external,
                skillsDir = ctx.engine.skillsDir,
                allowHostDirect = root.kind == WorkEnvKind.HOST_DIRECT,
                target = target,
            ),
        )
        return if (result.timedOut) {
            err(ShellResultText.timeout(timeout, result))
        } else {
            plain(ShellResultText.success(result))
        }
    }

    private fun intArg(arguments: JsonObject): Int? =
        arguments["timeout_seconds"]?.jsonPrimitive?.intOrNull

    private fun prop(description: String, type: String = "string") = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    companion object {
        const val TOOL_NAME = "workenv_shell"
        const val TIMEOUT_MIN_SECONDS = 5
        const val TIMEOUT_MAX_SECONDS = 600
        private val DEFAULT_TIMEOUT_SECONDS = ShellExecutor.DEFAULT_TIMEOUT_SECONDS
    }
}

// 结果文本拼装（纯函数）：结果行 = `exit=<n> · <ms>ms · mode=<session|oneshot>` + 合流输出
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
