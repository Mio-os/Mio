package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.resolveSessionRuntime
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.WorkEnvExtension
import com.mine.minechat.core.workenv.WorkEnvEngine
import com.mine.minechat.core.workenv.filecore.RootResolver
import com.mine.minechat.core.workenv.filecore.WorkEnvFileException
import com.mine.minechat.core.workenv.linuxenv.WorkEnvShellException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.regex.PatternSyntaxException

/**
 * 工作环境工具共享上下文（九件套唯一解析与收敛点）：
 * 运行时经 [resolveSessionRuntime] 读**本次生成所属会话**快照 → workenvId → 工作区 `files/` 根
 * （无会话才回退当前助手；零管线改动，照 KnowledgeTool 先例）。
 * 四段错误文本 = 方案 §3.4 契约：未选助手 / 助手不存在 / 未绑定 / 已删除；
 * [run] 把 WorkEnvFileException 等一切失败收敛为可读 `❌` 文本——**绝不向聊天链路抛异常**。
 */
class WorkEnvToolContext(
    val engine: WorkEnvEngine,
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
) {

    /** 解析结果：Ok = 工作区文件根（meta.json 在根外，天然不可达，方案 D8）；Err = 现成可读错误。 */
    sealed interface Root {
        /** [envId] 供 shell 工具执行与审批放行键消费（M2方案 §3.6），文件八件套不碰。
         * [dir] = workspace 根（M7 恒 files/）；[external] = 外部根（未开启/不可用 = null）。 */
        data class Ok(
            val envId: String,
            val dir: File,
            val envName: String,
            val external: File? = null,
            val externalError: String? = null,
        ) : Root

        data class Err(val content: ToolResultContent) : Root
    }

    suspend fun resolveRoot(): Root {
        val runtime = resolveSessionRuntime(selection, sessionRepo, assistantRepo)
            ?: return Root.Err(err("当前未选中助手，无法操作工作环境。"))
        val workenvId = runtime.config.workenvId
        if (workenvId.isBlank()) {
            return Root.Err(err("当前会话未绑定工作环境，请在会话工具设置的「本地工具」中绑定。"))
        }
        val env = engine.store.getById(workenvId)
            ?: return Root.Err(err("绑定的工作环境已删除，请在会话工具设置中重新绑定。"))
        val roots = engine.roots(workenvId)
            ?: return Root.Err(err("绑定的工作环境已删除，请在会话工具设置中重新绑定。"))
        return Root.Ok(workenvId, roots.workspace, env.name, roots.external, roots.externalError)
    }

    /** M7 双根路径解析：默认 workspace，`ext/...` 走外部；外部不可用 = 可读错误。 */
    fun resolvePath(root: Root.Ok, raw: String): RootResolver.Resolved {
        if (RootResolver.isExternal(raw) && root.external == null) {
            throw WorkEnvFileException(root.externalError ?: "未开启外部目录（工作区详情 → 配置 → 工作区拓展）")
        }
        return RootResolver.resolve(root.dir, root.external, raw)
    }

    /** M6：读本区拓展配置（原生 shell 用；工作区不存在 = null）。 */
    suspend fun extension(envId: String): WorkEnvExtension? = engine.store.extensionFor(envId)

    /** 失败态统一收敛。CancellationException 必须先重抛（catch 顺序契约对齐 ToolDispatcherImpl）。 */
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
        fun err(message: String) = ToolResultContent("❌ $message", isError = true)
        fun ok(message: String) = ToolResultContent("✅ $message")
        fun plain(text: String) = ToolResultContent(text)

        /** 取字符串参数（trim 后空串 = 缺省 null）。 */
        fun str(arguments: JsonObject, key: String): String? =
            arguments[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        /** 取布尔参数（缺省 false）。 */
        fun bool(arguments: JsonObject, key: String): Boolean =
            arguments[key]?.jsonPrimitive?.booleanOrNull ?: false

        fun fmtBytes(bytes: Long): String = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
