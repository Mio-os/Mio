package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.resolveSessionRuntime
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.sessionPermissionEnvironment
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.env.EnvironmentDescriptor
import com.mine.mio.core.workenv.env.EnvironmentPathPolicy
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.env.ResolvedPath
import com.mine.mio.core.workenv.filecore.FileOps
import com.mine.mio.core.workenv.filecore.PatchParser
import com.mine.mio.core.workenv.filecore.WorkEnvFileException
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.ConcurrentHashMap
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
    // 图库媒体仓库与编解码器（供 workenv_read_file 统一读取工作区/图库图片与媒体文件）
    val media: MediaRepository? = null,
    val mediaCodec: PlatformMediaCodec = PlatformMediaCodec.Noop,
) {

    // 解析结果：Ok = 工作区文件根；Err = 现成可读错误
    sealed interface Root {
        // envId 供 shell 工具与审批放行键消费；dir = workspace 根；external = 外部根（未开启 = null）
        class Ok internal constructor(
            val envId: String,
            val kind: WorkEnvKind,
            val dir: File,
            val envName: String,
            val external: File? = null,
            val externalError: String? = null,
            val environment: com.mine.mio.core.domain.tool.PermissionEnvironment,
            internal val paths: EnvironmentPathPolicy,
            val cwd: String,
            val cwdFile: File?,
            val descriptor: EnvironmentDescriptor,
        ) : Root {

            fun shellCwd(raw: String?): String = shellCwdResolved(raw).first

            fun shellCwdResolved(raw: String?): Pair<String, File?> =
                paths.resolveShellCwd(cwd, cwdFile, raw)
        }

        data class Err(val content: ToolResultContent) : Root
    }

    // sessionId = 本次工具调用的会话身份（ToolCallContext.sessionId）；空 = 回退全局选中（直调/测试）
    suspend fun resolveRoot(sessionId: String?, runtimeConfig: com.mine.mio.core.model.SessionConfig? = null): Root {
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
        val workspaceId = runtime.config.workspaceId
        val workenvId = runtime.config.workenvId
        val roots = when {
            workspaceId.isNotBlank() -> engine.workspaceRoots(workspaceId)
                ?: return Root.Err(err("绑定的工作区已删除或目录不可访问，请在侧边栏重新选择工作区。"))
            workenvId.isNotBlank() -> {
                engine.store.getById(workenvId)
                    ?: return Root.Err(err("绑定的工作环境已删除，请在「会话配置 → 绑定」重新选择工作环境。"))
                engine.roots(workenvId)
                    ?: return Root.Err(err("绑定的工作环境已删除，请在「会话配置 → 绑定」重新选择工作环境。"))
            }
            else -> engine.defaultNativeRoots()
        }
        val envName = when {
            workspaceId.isNotBlank() -> engine.workspaceStore.getById(workspaceId)?.name ?: "工作区"
            workenvId.isNotBlank() -> engine.store.getById(workenvId)?.name ?: "工作环境"
            else -> "默认原生环境"
        }
        val resolvedDir = roots.paths.directory(runtime.config.workspaceCwd)
        val cwd = resolvedDir?.first ?: if (workspaceId.isNotBlank() || workenvId.isBlank()) {
            roots.paths.defaultCwd
        } else {
            runtime.config.workspaceCwd
        }
        val cwdFile = resolvedDir?.second ?: if (workspaceId.isNotBlank() || workenvId.isBlank()) {
            roots.workspace
        } else {
            null
        }
        val environment = engine.sessionPermissionEnvironment(
            workspaceId = workspaceId,
            workenvId = workenvId,
            bindingId = runtime.config.workspaceBindingId,
        )
        return Root.Ok(
            envId = workenvId,
            kind = roots.kind,
            dir = roots.workspace,
            envName = envName,
            external = roots.external,
            externalError = roots.externalError,
            environment = environment,
            paths = roots.paths,
            cwd = cwd,
            cwdFile = cwdFile,
            descriptor = roots.descriptor,
        )
    }

    suspend fun resolveRoot(call: ToolCallContext, shell: Boolean = false): Root {
        val root = resolveRoot(call.sessionId, call.runtimeConfig)
        if (root !is Root.Ok) return root
        val environment = root.environment
        val pinned = call.workspaceConfig
        if (pinned != null) {
            val pinnedCwd = root.paths.directory(pinned.workspaceCwd)?.first ?: pinned.workspaceCwd
            if (pinned.workenvId != root.envId ||
                (pinned.workenvId.isNotBlank() && (pinned.workspaceBindingId != environment.bindingId ||
                    pinnedCwd != root.cwd || call.workspace?.files?.isCurrent() == false))
            ) {
                return Root.Err(err("运行所绑定的工作目录已变更，请重新发起操作。"))
            }
        }
        if (call.permissionEnvironment != null && call.permissionEnvironment != environment) {
            return Root.Err(err("工作区授权已变更，请重新发起操作。"))
        }
        val run = call.workspace
        if (run != null) {
            val paths = when {
                shell -> listOf(root.shellCwd(str(call.arguments, "cwd")))
                call.name == WorkEnvApplyPatchTool.TOOL_NAME ->
                    PatchParser.extractPaths(
                        call.arguments["patch_text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    ).ifEmpty { listOf("") }
                else ->
                    listOfNotNull(str(call.arguments, "path"), str(call.arguments, "source"), str(call.arguments, "destination"))
                        .ifEmpty { listOf("") }
            }
            if (run.touch(paths, shell || call.name in WRITE_TOOLS)) {
                return Root.Err(err("目标目录有新的项目指令，请查看下一请求中的项目指令后重试。"))
            }
        }
        return root
    }

    fun resolvePath(root: Root.Ok, raw: String): ResolvedPath {
        if (root.cwdFile == null && !root.paths.isExplicit(raw)) throw WorkEnvFileException(INVALID_CWD)
        return root.paths.resolve(root.cwd, raw)
    }

    // 会话级文件读取快照（mtime + 字节数）：防止读后文件被外部改动却被静默覆盖
    private data class FileReadStamp(val lastModified: Long, val length: Long)

    private val readStamps = ConcurrentHashMap<String, ConcurrentHashMap<String, FileReadStamp>>()

    private fun stampBucket(sessionId: String?): ConcurrentHashMap<String, FileReadStamp> =
        readStamps.computeIfAbsent(sessionId?.takeIf { it.isNotBlank() } ?: DEFAULT_STAMP_BUCKET) {
            ConcurrentHashMap()
        }

    fun targetFile(resolved: ResolvedPath): File =
        PrivilegedFileOps.safeCanonical(FileOps.resolveOrThrow(resolved.root, resolved.rel))

    fun recordFileRead(sessionId: String?, file: File) {
        val st = PrivilegedFileOps.stat(file, engine.privilegedFileBridge)
        if (st.exists && st.isFile) {
            stampBucket(sessionId)[PrivilegedFileOps.safeCanonical(file).path] =
                FileReadStamp(st.lastModifiedMs, st.sizeBytes)
        }
    }

    fun clearFileRead(sessionId: String?, file: File) {
        stampBucket(sessionId).remove(PrivilegedFileOps.safeCanonical(file).path)
    }

    fun checkNotStale(sessionId: String?, file: File, displayPath: String): String? {
        val stamp = stampBucket(sessionId)[PrivilegedFileOps.safeCanonical(file).path] ?: return null
        val st = PrivilegedFileOps.stat(file, engine.privilegedFileBridge)
        if (!st.exists) {
            return "文件 $displayPath 在上次读取后已被删除，请重新确认后再写入。"
        }
        if (st.lastModifiedMs != stamp.lastModified || st.sizeBytes != stamp.length) {
            return "文件 $displayPath 在上次读取后已发生外部变更，请先调用 workenv_read_file 重新读取后再修改。"
        }
        return null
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
        private const val DEFAULT_STAMP_BUCKET = "_default"
        private const val INVALID_CWD = "工作目录已失效，请在侧边栏重新选择工作区。"
        private val WRITE_TOOLS = setOf(
            "workenv_write_file",
            "workenv_edit_file",
            "workenv_apply_patch",
            "workenv_delete_file",
            "workenv_move_file",
        )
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
