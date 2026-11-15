package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.ToolApprovalPolicy
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.workenv.linuxenv.OneShotRunner
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File

// workenv_native_shell（危险直通模式）：宿主 Android /system/bin/sh -c，以应用 UID 执行，
// 与 proot 容器是两条独立通道、独立审批键；仅「全局 + 未选子集 + 已勾选原生 shell」时可用。
class WorkEnvNativeShellTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.minechat.core.model.ToolAccess.NATIVE,
        description = "【危险】以应用身份直接执行 Android 系统 shell（/system/bin/sh），不经过 Linux 容器。" +
            "可读取应用已获授权的全部文件（全局模式下含共享存储与应用私有数据），" +
            "仅在全文件模式且未限定子目录时可用；每条命令需用户审批。" +
            "普通文件操作优先用 workenv_* 文件工具，完整 Linux 环境用 workenv_shell。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("command", prop("shell 命令文本（Toybox/mksh，不是 GNU bash）"))
                    put("cwd", prop("工作目录（绝对路径，或相对当前工作根）；缺省 = 当前工作根"))
                    put("timeout_seconds", prop("超时秒数（5..300），缺省 30", type = "integer"))
                },
            )
            put("required", buildJsonArray { add("command") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
        approval = ToolApprovalPolicy.ASK,
    )

    override fun approvalDisplay(arguments: JsonObject): String =
        "原生 Shell（应用身份，可读应用数据）\n${str(arguments, "command") ?: TOOL_NAME}"

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = ctx.run {
        when (val root = ctx.resolveRoot(call, shell = true)) {
            is WorkEnvToolContext.Root.Err -> root.content
            is WorkEnvToolContext.Root.Ok -> execute(root, arguments)
        }
    }

    private suspend fun execute(
        root: WorkEnvToolContext.Root.Ok,
        arguments: JsonObject,
    ): ToolResultContent {
        val extension = ctx.extension(root.envId)
            ?: return err("工作环境不存在或已删除，请重新绑定。")
        if (!extension.global) return err("原生 shell 需要先开启「全文件访问」并授权。")
        if (extension.path.isNotBlank()) {
            return err("已限定子目录：原生 shell 没有目录围栏，不能用；请在子集模式下用 workenv_shell（容器）。")
        }
        if (!extension.nativeShell) return err("本工作区未启用原生 shell（配置 → 工作区拓展）。")
        if (root.external == null) {
            return err(root.externalError ?: "全文件访问权限未授予或已被撤销。")
        }

        val command = str(arguments, "command") ?: return err("缺少命令参数 command。")
        val timeout = arguments["timeout_seconds"]?.jsonPrimitive?.intOrNull
            ?.coerceIn(TIMEOUT_MIN_SECONDS, TIMEOUT_MAX_SECONDS) ?: DEFAULT_TIMEOUT_SECONDS
        val cwd = resolveCwd(root, str(arguments, "cwd"))
            ?: return err("工作目录不存在：${str(arguments, "cwd")}")

        val started = System.currentTimeMillis()
        // 同款取消线：runInterruptible（取消 → 线程中断 → OneShotRunner 杀进程）；取消直接上抛，
        // 绝不吞成工具错误文本（原 runCatching 连 CancellationException 一起吞，取消会假死到超时）
        val outcome = try {
            runInterruptible {
                OneShotRunner.run(
                    argv = listOf("/system/bin/sh", "-c", command),
                    env = emptyMap(),
                    timeoutMs = timeout * 1000L,
                    workingDirectory = cwd,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return err("原生 shell 启动失败：${e.message ?: e.javaClass.simpleName}")
        }
        val elapsed = System.currentTimeMillis() - started
        val body = outcome.output.trimEnd().ifEmpty { "（无输出）" }
        val tail = if (outcome.truncated) "\n……（输出超 128KB 已截断，仅保留开头）" else ""
        return if (outcome.timedOut) {
            err("命令超时（${timeout}s，已强制结束）\n$body$tail")
        } else {
            plain("exit=${outcome.exit} · ${elapsed}ms · mode=native\n$body$tail")
        }
    }

    // cwd 允许绝对路径（native 模式可 cd 到任何授权目录）或相对当前根
    private fun resolveCwd(root: WorkEnvToolContext.Root.Ok, raw: String?): File? {
        if (raw.isNullOrBlank()) return root.dir
        val target = when {
            raw == "/workspace" -> root.dir
            raw.startsWith("/workspace/") -> File(root.dir, raw.removePrefix("/workspace/"))
            raw == "/ext" -> root.external ?: return null
            raw.startsWith("/ext/") -> File(root.external ?: return null, raw.removePrefix("/ext/"))
            File(raw).isAbsolute -> File(raw)
            else -> File(root.dir, raw)
        }
        val canonical = runCatching { target.canonicalFile }.getOrNull() ?: return null
        return canonical.takeIf { it.isDirectory }
    }

    private fun prop(description: String, type: String = "string") = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    companion object {
        const val TOOL_NAME = "workenv_native_shell"
        const val TIMEOUT_MIN_SECONDS = 5
        const val TIMEOUT_MAX_SECONDS = 300
        private const val DEFAULT_TIMEOUT_SECONDS = 30
    }
}
