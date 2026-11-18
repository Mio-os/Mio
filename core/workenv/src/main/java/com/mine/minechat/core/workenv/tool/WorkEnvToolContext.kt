package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.resolveSessionRuntime
import com.mine.minechat.core.domain.tool.BackgroundResultSink
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.workenv.WorkEnvEngine
import com.mine.minechat.core.workenv.permissionEnvironment
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.workenv.filecore.RootResolver
import com.mine.minechat.core.workenv.filecore.WorkEnvFileException
import com.mine.minechat.core.workenv.linuxenv.WorkEnvShellException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.regex.PatternSyntaxException

// 工作环境工具共享上下文（工具唯一解析与收敛点）：按本次会话快照解析 workenvId → 工作区根；
// run 把一切失败收敛为可读 ❌ 文本，绝不向聊天链路抛异常。
class WorkEnvToolContext(
    val engine: WorkEnvEngine,
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    // 后台作业完成事件总线（bg_run 终态投 AgentEvent，AgentEventWiring 消费拉起一轮）；
    // null = 测试/未装配不发事件，作业执行不受影响
    val events: BackgroundResultSink? = null,
) {

    // 解析结果：Ok = 工作区文件根；Err = 现成可读错误
    sealed interface Root {
        // envId 供 shell 工具与审批放行键消费；dir = workspace 根；external = 外部根（未开启 = null）
        class Ok internal constructor(
            val envId: String,
            val dir: File,
            val envName: String,
            val external: File? = null,
            val externalError: String? = null,
            val environment: com.mine.minechat.core.domain.tool.PermissionEnvironment,
            internal val paths: RootResolver,
            val cwd: String,
            val cwdFile: File?,
        ) : Root {

            fun shellCwd(raw: String?): String {
                if (raw?.startsWith("/") == true) return raw
                if (cwdFile == null) throw WorkEnvFileException(INVALID_CWD)
                return if (raw.isNullOrBlank()) cwd else cwd.trimEnd('/') + "/" + raw
            }
        }

        data class Err(val content: ToolResultContent) : Root
    }

    // sessionId = 本次工具调用的会话身份（ToolCallContext.sessionId）；空 = 回退全局选中（直调/测试）
    suspend fun resolveRoot(sessionId: String?, runtimeConfig: com.mine.minechat.core.model.SessionConfig? = null): Root {
        if (!sessionId.isNullOrBlank() && sessionRepo.getById(sessionId) == null) {
            return Root.Err(err("执行会话已失效。"))
        }
        val runtime = resolveSessionRuntime(
            sessionId?.takeIf { it.isNotBlank() } ?: selection.selectedSessionId.value,
            selection,
            sessionRepo,
            assistantRepo,
            runtimeConfig,
        )
            ?: return Root.Err(err("当前未选中助手，无法操作工作环境。"))
        val workenvId = runtime.config.workenvId
        if (workenvId.isBlank()) {
            return Root.Err(err("当前运行未绑定工作区，请在「绑定」页选择。"))
        }
        val env = engine.store.getById(workenvId)
            ?: return Root.Err(err("绑定的工作环境已删除，请在「绑定」页重新绑定。"))
        val roots = engine.roots(workenvId)
            ?: return Root.Err(err("绑定的工作环境已删除，请在「绑定」页重新选择。"))
        val cwd = runtime.config.workspaceCwd
        val cwdFile = roots.paths.directory(cwd)?.second
        val environment = roots.permissionEnvironment(workenvId).copy(bindingId = runtime.config.workspaceBindingId)
        return Root.Ok(workenvId, roots.workspace, env.name, roots.external, roots.externalError, environment, roots.paths, cwd, cwdFile)
    }

    suspend fun resolveRoot(call: ToolCallContext, shell: Boolean = false): Root {
        val root = resolveRoot(call.sessionId, call.runtimeConfig)
        if (root !is Root.Ok) return root
        val environment = root.environment
        val pinned = call.workspaceConfig
        if (pinned != null && (pinned.workenvId != root.envId || pinned.workspaceBindingId != environment.bindingId || pinned.workspaceCwd != root.cwd ||
                call.workspace?.files?.isCurrent() == false)) {
            return Root.Err(err("运行所绑定的工作目录已变更，请重新发起操作。"))
        }
        if (call.permissionEnvironment != null && call.permissionEnvironment != environment) {
            return Root.Err(err("工作区授权已变更，请重新发起操作。"))
        }
        val run = call.workspace
        if (run != null) {
            val paths = if (shell) listOf(root.shellCwd(str(call.arguments, "cwd"))) else
                listOfNotNull(str(call.arguments, "path"), str(call.arguments, "source"), str(call.arguments, "destination"))
                    .ifEmpty { listOf("") }
            if (run.touch(paths, shell || call.name in WRITE_TOOLS)) {
                return Root.Err(err("目标目录有新的项目指令，请查看下一请求中的项目指令后重试。"))
            }
        }
        return root
    }

    fun resolvePath(root: Root.Ok, raw: String): RootResolver.Resolved {
        if (root.cwdFile == null && !RootResolver.isExplicit(raw)) throw WorkEnvFileException(INVALID_CWD)
        return root.paths.resolve(root.cwd, raw)
    }

    // 失败态统一收敛。CancellationException 必须先重抛
    suspend fun run(block: suspend () -> ToolResultContent): ToolResultContent = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: WorkEnvFileException) {
        err(e.message ?: "文件操作失败")
    } catch (e: WorkEnvShellException) {
        err(e.message ?: "shell 执行失败")
    } catch (e: PatternSyntaxException) {
        err("正则或 glob 模式非法：${e.description ?: e.message}")
    } catch (e: Exception) {
        err("操作失败：${e.message ?: e.javaClass.simpleName}")
    }

    companion object {
        private const val INVALID_CWD = "工作目录已失效，请在「绑定」页重新选择。"
        private val WRITE_TOOLS = setOf("workenv_write_file", "workenv_edit_file", "workenv_delete_file", "workenv_move_file")
        fun err(message: String) = ToolResultContent("❌ $message", isError = true)
        fun ok(message: String) = ToolResultContent("✅ $message")
        fun plain(text: String) = ToolResultContent(text)

        // 取字符串参数（trim 后空串 = 缺省 null）
        fun str(arguments: JsonObject, key: String): String? =
            arguments[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        // 取布尔参数（缺省 false）
        fun bool(arguments: JsonObject, key: String): Boolean =
            arguments[key]?.jsonPrimitive?.booleanOrNull ?: false

        // 取整数参数（缺省/非法 = null）
        fun int(arguments: JsonObject, key: String): Int? =
            arguments[key]?.jsonPrimitive?.intOrNull

        fun fmtBytes(bytes: Long): String = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
