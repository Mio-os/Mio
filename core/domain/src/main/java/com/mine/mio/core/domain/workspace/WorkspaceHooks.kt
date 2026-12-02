package com.mine.mio.core.domain.workspace

import com.mine.mio.core.domain.lifecycle.HookErrorPolicy
import com.mine.mio.core.domain.lifecycle.HookMatcher
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

const val WORKSPACE_HOOKS_REL_PATH: String = ".mio/hooks.json"
const val WORKSPACE_HOOKS_ASSET_TYPE: String = "HOOKS"
const val WORKSPACE_HOOKS_MAX_BYTES: Int = 128 * 1024
const val WORKSPACE_HOOK_DEFAULT_TIMEOUT_MS: Long = 15_000L
const val WORKSPACE_HOOK_MIN_TIMEOUT_MS: Long = 500L
const val WORKSPACE_HOOK_MAX_TIMEOUT_MS: Long = 120_000L

@Serializable
enum class WorkspaceHookTarget {
    NATIVE,
    CONTAINER,
}

data class WorkspaceHookSpec(
    val event: String,
    val command: String,
    val matcher: String? = null,
    val target: WorkspaceHookTarget = WorkspaceHookTarget.NATIVE,
    val priority: Int = 100,
    val timeoutMs: Long = WORKSPACE_HOOK_DEFAULT_TIMEOUT_MS,
    val onError: HookErrorPolicy = HookErrorPolicy.ALLOW,
    val label: String? = null,
)

data class WorkspaceCommandOutcome(
    val exit: Int,
    val output: String,
    val timedOut: Boolean = false,
    val error: String? = null,
)

// 工作区命令钩子执行端口（纯 JVM 契约）：由 core:workenv 委托 ShellBackendRouter 实现，三端同源。
interface WorkspaceCommandExecutor {
    suspend fun execute(
        command: String,
        target: WorkspaceHookTarget,
        timeoutMs: Long,
        stdin: String,
        env: Map<String, String>,
    ): WorkspaceCommandOutcome
}

data class WorkspaceHookMountResult(
    val mountedCount: Int = 0,
    val pendingTrustId: String? = null,
    val notice: String? = null,
)

// 单轮工作区命令钩子装载口：每轮启动按当下 WorkspaceRun 动态解析并挂入 HookScope.Run(runId)，
// 切工作区/切目录后下一轮自动换载，回合结束由 TurnPipelineRegistry.clearScope(HookScope.Run) 回收。
interface WorkspaceHookLoader {
    suspend fun mountForRun(
        runId: String,
        sessionId: String,
        workspace: WorkspaceRun,
        registry: TurnPipelineRegistry,
    ): WorkspaceHookMountResult

    object None : WorkspaceHookLoader {
        override suspend fun mountForRun(
            runId: String,
            sessionId: String,
            workspace: WorkspaceRun,
            registry: TurnPipelineRegistry,
        ): WorkspaceHookMountResult = WorkspaceHookMountResult()
    }
}

object WorkspaceHooksParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    val SUPPORTED_EVENTS: Set<String> = setOf(
        "turn.before",
        "turn.stopping",
        "turn.after",
        "turn.committed",
        "turn.error",
        "step.before",
        "step.after",
        "request.before",
        "request.after",
        "tool.before",
        "tool.after",
        "tool.error",
        "compact.before",
        "compact.error",
        "permission.request",
    )

    fun parse(rawJson: String): List<WorkspaceHookSpec> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val array = root["hooks"] as? JsonArray ?: return emptyList()
        val result = mutableListOf<WorkspaceHookSpec>()
        for (item in array) {
            val obj = item as? JsonObject ?: continue
            val event = obj["event"]?.jsonPrimitive?.content?.trim().orEmpty()
            val command = obj["command"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (event !in SUPPORTED_EVENTS || command.isBlank()) continue
            val matcher = obj["matcher"]?.jsonPrimitive?.content?.trim()?.takeIf(String::isNotBlank)
            if (matcher != null && matcher != "*" && runCatching { Regex(matcher) }.isFailure) continue
            val targetRaw = obj["target"]?.jsonPrimitive?.content?.trim()?.lowercase().orEmpty()
            val target = when (targetRaw) {
                "", "native", "auto" -> WorkspaceHookTarget.NATIVE
                "container", "proot" -> WorkspaceHookTarget.CONTAINER
                else -> WorkspaceHookTarget.NATIVE
            }
            val priority = obj["priority"]?.jsonPrimitive?.intOrNull ?: 100
            val timeoutMs = (obj["timeoutMs"]?.jsonPrimitive?.longOrNull ?: WORKSPACE_HOOK_DEFAULT_TIMEOUT_MS)
                .coerceIn(WORKSPACE_HOOK_MIN_TIMEOUT_MS, WORKSPACE_HOOK_MAX_TIMEOUT_MS)
            val onError = when (obj["onError"]?.jsonPrimitive?.content?.trim()?.lowercase()) {
                "deny" -> HookErrorPolicy.DENY
                else -> HookErrorPolicy.ALLOW
            }
            val label = obj["label"]?.jsonPrimitive?.content?.trim()?.takeIf(String::isNotBlank)
            result += WorkspaceHookSpec(
                event = event,
                command = command,
                matcher = matcher,
                target = target,
                priority = priority,
                timeoutMs = timeoutMs,
                onError = onError,
                label = label,
            )
        }
        return result
    }
}
