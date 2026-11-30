package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.session.SubagentSettlement
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.SessionPermission

// 子代理派发工具 agent_run：同步校验（可读错误）→ 建后台子代理（真会话行）→ 立即回 jobId。
// 子代理生成走普通会话管线（SessionTurnService），完成后经 AgentEvent 把报告送回直接父会话；
// 每会话活跃上限 5。
class AgentRunTool(private val deps: AgentToolDeps) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "后台派遣子代理完成任务，立即返回子代理 ID，完成后自动向本会话回报。" +
            "默认使用独立上下文；fork_parent=true 时携带父会话近期记录。" +
            "当最终答复需要这份结果，或用户明确要求等齐后汇总时，对每个必需的派遣设置 require_result=true。" +
            "等待期间可继续做其他工作或报告进度，收到所有必需结果后再汇总，分别说明失败和已停止的任务。普通后台派遣可先收尾。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("require_result", buildJsonObject {
                        put("type", "boolean")
                        put("description", "本轮最终答复需要读取这次子执行的结算结果时设为 true，默认 false。")
                    })
                    put(
                        "task",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "任务目标与预期产出；未携带父会话记录时须提供必要背景")
                        },
                    )
                    put(
                        "title",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "简短任务标题；省略时取任务前 24 字")
                        },
                    )
                    put(
                        "model_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "子代理模型 ID；默认继承当前会话模型")
                        },
                    )
                    put(
                        "fork_parent",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "是否携带父会话历史作为背景，默认 false")
                        },
                    )
                    put(
                        "fork_mode",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("window"); add("cache_prefix") })
                            put("description", "fork_parent=true 时生效：window（默认，近 8k 窗口）或 cache_prefix（锁同模型同预设完整继承至父末轮，直吃父 KV 缓存）")
                        },
                    )
                    put(
                        "allowed_tools",
                        buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject { put("type", "string") })
                            put("description", "可选子代理工具白名单（仅允许父会话已开放工具的子集，默认继承父工具集）")
                        },
                    )
                    put(
                        "permission_mode",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("plan"); add("guarded"); add("full") })
                            put("description", "可选权限收窄档位（只收不放，不得宽于父会话当前权限；如只读调研传 plan）")
                        },
                    )
                    put(
                        "max_steps",
                        buildJsonObject {
                            put("type", "integer")
                            put("description", "可选子代理最大步数（1–64，默认 32）")
                        },
                    )
                    put(
                        "role_prompt",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "可选子代理专职系统指令（cache_prefix 模式下不可设置）")
                        },
                    )
                    put(
                        "isolation",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("none"); add("worktree") })
                            put("description", "可选隔离模式：none（默认，共享工作目录）或 worktree（仅 Git 仓库且环境有 git 时创建独立临时分支工作树）")
                        },
                    )
                    put(
                        "detach",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "是否脱离父会话停机生命周期：false（默认，父会话点击停止时级联取消子代理）或 true（独立后台运行，父停机不级联取消；不可与 require_result=true 同用）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("task") })
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
        timeoutMs = 0L,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val task = arguments["task"]?.let { runSuspendCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            ?.trim().orEmpty()
        if (task.isEmpty()) return ToolResultContent("❌ 子代理任务为空（task 必填）。", isError = true)
        val requireResult = arguments["require_result"]?.let { value ->
            (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                ?: return ToolResultContent("❌ require_result 须为布尔值 true 或 false。", isError = true)
        } ?: false
        if (requireResult && !call.acceptsRequiredReceipts) {
            return ToolResultContent("❌ 当前执行不支持等齐子代理报告。此次派遣未启动。", isError = true)
        }

        // 父归属读调用身份（谁在跑这轮生成就挂谁名下）；出生锚 = 本轮终稿行
        val sessionId = call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 子代理缺少会话上下文（无选中会话）。", isError = true)
        val session = deps.sessions.getById(sessionId)
            ?: return ToolResultContent("❌ 子代理缺少会话上下文（会话已删除）。", isError = true)
        if (session.depth >= AgentToolCore.MAX_DEPTH) {
            return ToolResultContent(
                "❌ 子代理深度已达上限（最多 ${AgentToolCore.MAX_DEPTH} 层），不能再派发。",
                isError = true,
            )
        }
        val assistant = deps.assistants.getById(session.assistantId)
            ?: return ToolResultContent("❌ 子代理缺少助手上下文（助手已删除）。", isError = true)

        val title = arguments["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val parentModelId = (call.runtimeConfig ?: AgentConfigResolver.forSession(session, assistant)).chatModelId
        val explicitModelId = arguments["model_id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val modelId = explicitModelId ?: parentModelId
        AgentToolCore.modelError(deps.models, deps.providers, modelId)?.let {
            return ToolResultContent("❌ 子代理模型不可用：$it", isError = true)
        }

        val rolePrompt = arguments["role_prompt"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val maxSteps = arguments["max_steps"]?.let { value ->
            val n = (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                ?: return ToolResultContent("❌ max_steps 须为 1–64 之间的整数。", isError = true)
            if (n !in 1..64) return ToolResultContent("❌ max_steps 须在 1–64 之间（收到 $n）。", isError = true)
            n
        }
        val requestedPermission = arguments["permission_mode"]?.let { value ->
            val raw = (value as? JsonPrimitive)?.contentOrNull
            SessionPermission.parseOrNull(raw)
                ?: return ToolResultContent("❌ permission_mode 仅支持 \"plan\"、\"guarded\" 或 \"full\"。", isError = true)
        }
        val effectiveMaxPermission = if (requestedPermission != null || call.maxPermissionMode != null) {
            call.permission.narrowWith(call.maxPermissionMode).narrowWith(requestedPermission)
        } else null
        val allowedTools = arguments["allowed_tools"]?.let { value ->
            val arr = value as? JsonArray
                ?: return ToolResultContent("❌ allowed_tools 须为工具名字符串数组。", isError = true)
            val parsed = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                .filterNot { it == TOOL_NAME }
                .toSet()
            if (parsed.isEmpty()) return ToolResultContent("❌ allowed_tools 不能为空数组。", isError = true)
            val parentOffered = call.offeredToolNames
            val narrowed = if (parentOffered != null) parsed.intersect(parentOffered) else parsed
            if (narrowed.isEmpty()) {
                return ToolResultContent("❌ allowed_tools 中的工具均不在父会话当前可用范围内。", isError = true)
            }
            narrowed
        }

        // fork：window = 近 8k 窗口；cache_prefix = 锁同模型/同预设完整继承至父末轮以复用父 KV 缓存。
        val fork = arguments["fork_parent"]?.jsonPrimitive?.booleanOrNull ?: false
        val forkMode = arguments["fork_mode"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()?.ifEmpty { "window" } ?: "window"
        if (forkMode != "window" && forkMode != "cache_prefix") {
            return ToolResultContent("❌ fork_mode 仅支持 \"window\" 或 \"cache_prefix\"。", isError = true)
        }
        if (forkMode == "cache_prefix") {
            if (!fork) return ToolResultContent("❌ fork_mode=\"cache_prefix\" 须同时设置 fork_parent=true。", isError = true)
            if (explicitModelId != null && explicitModelId != parentModelId) {
                return ToolResultContent("❌ fork_mode=\"cache_prefix\" 要求与父会话同模型以命中 KV 缓存，请省略 model_id。", isError = true)
            }
            if (rolePrompt != null) {
                return ToolResultContent("❌ fork_mode=\"cache_prefix\" 不可覆写 role_prompt（改动系统前缀会击穿父缓存）。", isError = true)
            }
        }
        val forkIds = if (fork) {
            deps.messageRepo?.let { repo ->
                runSuspendCatching {
                    val timeline = repo.getTimeline(sessionId).messages
                    if (forkMode == "cache_prefix") timeline.map { it.id }
                    else forkWindowIds(timeline, FORK_MAX_CHARS)
                }.getOrNull()
            }.orEmpty()
        } else {
            emptyList()
        }

        val isolation = arguments["isolation"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()?.ifEmpty { "none" } ?: "none"
        if (isolation != "none" && isolation != "worktree") {
            return ToolResultContent("❌ isolation 仅支持 \"none\" 或 \"worktree\"。", isError = true)
        }
        val detach = arguments["detach"]?.let { value ->
            (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                ?: return ToolResultContent("❌ detach 须为布尔值 true 或 false。", isError = true)
        } ?: false
        if (requireResult && detach) {
            return ToolResultContent("❌ require_result=true 时不能设置 detach=true（必需回执的子代理须随父回合生命周期管理）。", isError = true)
        }

        val started = deps.backgroundJobs.start(
            parentContext = call.context,
            parentConfig = call.runtimeConfig ?: call.workspaceConfig,
            task = task,
            title = title ?: task,
            sessionId = sessionId,
            assistantId = session.assistantId,
            modelId = modelId,
            originMessageId = call.replyId,
            forkSourceSessionId = sessionId.takeIf { forkIds.isNotEmpty() },
            forkMessageIds = forkIds,
            requireResult = requireResult,
            isolation = isolation,
            cascadeStopWithParent = !detach,
            allowedToolNames = allowedTools,
            maxPermissionMode = effectiveMaxPermission,
            maxSteps = maxSteps,
            rolePromptOverride = rolePrompt,
        )
        return when (started) {
            is AgentBackgroundJobs.StartOutcome.Started -> {
                val jobId = started.jobId
                val wtNote = started.worktreeBranch?.let { br ->
                    "（已隔离至临时分支 $br，目录：${started.worktreePath}）"
                }.orEmpty()
                if (requireResult) {
                    ToolResultContent(
                        "✅ 已后台启动子代理 $jobId$wtNote。本轮将收到这次执行的报告，读到结果后再完成最终答复。",
                        requiredReceiptId = SubagentSettlement.receiptId(jobId, started.executionId),
                    )
                } else {
                    ToolResultContent("✅ 已后台启动子代理 $jobId$wtNote（不阻塞当前对话；完成后会收到一条带书面报告的通知，过程可在「子代理」面板查看）。")
                }
            }
            AgentBackgroundJobs.StartOutcome.AtCapacity -> ToolResultContent(
                "❌ 后台子代理已达上限（每会话最多 ${AgentBackgroundJobs.MAX_ACTIVE_PER_SESSION} 个活跃），等一个完成再派。",
                isError = true,
            )
            is AgentBackgroundJobs.StartOutcome.Failed -> ToolResultContent(
                "❌ 子代理启动失败：${started.reason}",
                isError = true,
            )
        }
    }

    companion object {
        const val TOOL_NAME = "agent_run"
    }
}

// fork 窗口字符预算：父会话最近对话的拷贝上限（保尾弃头，切口对齐轮边界）。
internal const val FORK_MAX_CHARS = 8_000
