package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.ToolApprovalPolicy
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.workenv.linuxenv.ShellExecutor
import com.mine.minechat.core.workenv.linuxenv.ShellResult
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

// workenv_shell：proot 容器内执行 shell 命令；审批由分发管道统一（approval = ASK）。
// 基建失败收敛为 ❌ 可读文本；非零退出码不是失败——原样回填 exit=N 供模型自纠；超时带部分输出。
class WorkEnvShellTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.minechat.core.model.ToolAccess.SHELL,
        description = "在工作区的 Linux 环境（容器）内执行一条非交互 shell 命令。" +
            "私有工作区挂载在 /workspace，共享存储开启并授权时挂载在 /ext；默认 cwd 为会话工作目录" +
            "（工作区与外部目录同时存在，互不覆盖）；全局技能目录挂载在 /skills" +
            "（技能脚本可原地执行，如 sh /skills/<技能名>/scripts/x.sh）；rg/jq/busybox 已在 PATH；" +
            "可用 apk add 装包但全局生效（共享底座，影响该环境所有会话）；" +
            "避免交互式/前台常驻命令（top、vim、裸 cat 等，会挂到超时）。" +
            "stdout+stderr 合流回传，超 128KB 截断；调用审批按会话权限档位执行。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("command", prop("shell 命令文本，如：ls -la /workspace"))
                    put("description", prop("这条命令要干什么的简短说明（≤60 字，审批卡展示用）"))
                    put("cwd", prop("工作目录：容器内绝对路径或相对会话工作目录的路径，省略时使用会话工作目录"))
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
        return "proot 命令以应用身份运行。\n$detail"
    }

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = ctx.run {
        when (val root = ctx.resolveRoot(call, shell = true)) {
            is WorkEnvToolContext.Root.Err -> root.content
            is WorkEnvToolContext.Root.Ok -> ctx.engine.changes.whileShellRuns(root.envId) { execute(root, arguments) }
        }
    }

    // 执行 → 结果文本（shell 执行自带 IO 调度；审批已由管道前置）
    private suspend fun execute(
        root: WorkEnvToolContext.Root.Ok,
        arguments: JsonObject,
    ): ToolResultContent {
        val command = str(arguments, "command") ?: return err("缺少命令参数 command。")
        val timeout = intArg(arguments)?.coerceIn(TIMEOUT_MIN_SECONDS, TIMEOUT_MAX_SECONDS)
            ?: DEFAULT_TIMEOUT_SECONDS
        val result = ctx.engine.shell.executeAuthorized(
            envId = root.envId,
            command = command,
            cwd = root.shellCwd(str(arguments, "cwd")),
            timeoutMs = timeout * 1_000L,
            external = root.external,
            project = root.dir,
        )
        return if (result.timedOut) {
            err(ShellResultText.timeout(timeout, result))
        } else {
            plain(ShellResultText.success(result) + "（不支持撤回）")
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
