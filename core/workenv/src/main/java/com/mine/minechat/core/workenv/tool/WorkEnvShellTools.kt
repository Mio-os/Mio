package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolApprovalDecision
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.domain.tool.ToolApprovalRequest
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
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
import java.util.UUID

/**
 * `workenv_shell`（第九件，M2方案 §3.6）：proot 容器内执行 shell 命令。
 * **审批闸门内嵌 invoke**（M2-D10：挂起点在两轮 SSE 空档，dispatch/Runner 零管线改动）；
 * 基建失败（未安装/损坏/proot 缺席）由 ShellExecutor 抛 WorkEnvShellException，[WorkEnvToolContext.run] 收敛为 ❌ 可读文本；
 * 非零退出码**不是失败**——原样回填 exit=N 供模型自纠；超时 = err 文本 + 已产出部分输出。
 */
class WorkEnvShellTool(
    private val ctx: WorkEnvToolContext,
    private val gate: ToolApprovalGate,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "在工作区的 Linux 环境（容器）内执行一条非交互 shell 命令。" +
            "工作区文件挂载在 /workspace（默认工作目录）；开启工作区拓展后，外部目录挂载在 /ext" +
            "（工作区与外部目录同时存在，互不覆盖）；rg/jq/busybox 已在 PATH；" +
            "可用 apk add 装包但全局生效（共享底座，影响该环境所有会话）；" +
            "避免交互式/前台常驻命令（top、vim、裸 cat 等，会挂到超时）。" +
            "stdout+stderr 合流回传，超 128KB 截断；每条命令需用户审批，被拒会收到可读错误。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("command", prop("shell 命令文本，如：ls -la /workspace"))
                    put("cwd", prop("工作目录：容器内绝对路径，或相对 /workspace 的路径；缺省 /workspace"))
                    put("timeout_seconds", prop("超时秒数（$TIMEOUT_MIN_SECONDS..$TIMEOUT_MAX_SECONDS），缺省 $DEFAULT_TIMEOUT_SECONDS", type = "integer"))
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
            is WorkEnvToolContext.Root.Ok -> approvedExecute(root, arguments)
        }
    }

    /** 审批三选 → 执行 → 结果文本（shell 执行自带 IO 调度，此处不再包 withContext）。 */
    private suspend fun approvedExecute(
        root: WorkEnvToolContext.Root.Ok,
        arguments: JsonObject,
    ): ToolResultContent {
        val command = str(arguments, "command") ?: return err("缺少命令参数 command。")
        val timeout = intArg(arguments)?.coerceIn(TIMEOUT_MIN_SECONDS, TIMEOUT_MAX_SECONDS)
            ?: DEFAULT_TIMEOUT_SECONDS
        val decision = gate.awaitApproval(
            ToolApprovalRequest(
                id = UUID.randomUUID().toString(),
                envId = root.envId,
                toolName = TOOL_NAME,
                displayText = command,
                createdAt = System.currentTimeMillis(),
            ),
        )
        if (decision == ToolApprovalDecision.DENY) return err(ShellResultText.DENIED)
        val result = ctx.engine.shell.execute(
            envId = root.envId,
            command = command,
            cwd = str(arguments, "cwd") ?: "",
            timeoutSeconds = timeout,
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
        const val TIMEOUT_MAX_SECONDS = 300
        private val DEFAULT_TIMEOUT_SECONDS = ShellExecutor.DEFAULT_TIMEOUT_SECONDS
    }
}

/** 结果文本拼装（纯函数，JVM 单测直钉）：结果行 = §3.6 `exit=<n> · <ms>ms · mode=<session|oneshot>` + 合流输出。 */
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
