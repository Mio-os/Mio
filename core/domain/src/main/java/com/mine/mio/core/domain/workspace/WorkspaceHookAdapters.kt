package com.mine.mio.core.domain.workspace

import com.mine.mio.core.domain.lifecycle.HookErrorPolicy
import com.mine.mio.core.domain.lifecycle.HookExecutionMode
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.lifecycle.TurnAfterContext
import com.mine.mio.core.domain.lifecycle.TurnAfterResult
import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnErrorContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.lifecycle.TurnStoppingInput
import com.mine.mio.core.domain.lifecycle.TurnStoppingResult
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.CompactBeforeDecision
import com.mine.mio.core.domain.tool.CompactErrorContext
import com.mine.mio.core.domain.tool.PermissionHookDecision
import com.mine.mio.core.domain.tool.PermissionRequestContext
import com.mine.mio.core.domain.tool.PreStepDecision
import com.mine.mio.core.domain.tool.RequestAfterContext
import com.mine.mio.core.domain.tool.RequestDecision
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolGateDecision
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.log.MineLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private const val TAG = "WorkspaceHooks"
private const val EXIT_BLOCK = 2

// 单轮工作区命令钩子装载器（纯 JVM）：
// 读取当下 WorkspaceRun 的 cwd/.mio/hooks.json → 走 WorkspaceTrustStore 零信任门（按工作区+cwd+sha256）
// → 仅在 TRUSTED 时挂入 HookScope.Run(runId)，回合结束由 registry.clearScope 自动回收。
class DefaultWorkspaceHookLoader(
    private val trustStore: WorkspaceTrustStore?,
    private val executorFactory: (WorkspaceRun) -> WorkspaceCommandExecutor?,
) : WorkspaceHookLoader {

    override suspend fun mountForRun(
        runId: String,
        sessionId: String,
        workspace: WorkspaceRun,
        registry: TurnPipelineRegistry,
    ): WorkspaceHookMountResult {
        if (!workspace.config.workspaceContext) return WorkspaceHookMountResult()
        val file = workspace.files.read(WORKSPACE_HOOKS_REL_PATH, WORKSPACE_HOOKS_MAX_BYTES)
            ?: return WorkspaceHookMountResult()
        val sha256 = WorkspaceHashes.sha256Hex(file.content)
        val trustRoot = "${workspace.config.workenvId.ifBlank { "default-native" }}:${workspace.cwd}"
        if (trustStore != null) {
            val state = trustStore.checkOrRegister(
                workspaceRoot = trustRoot,
                relativePath = WORKSPACE_HOOKS_REL_PATH,
                sha256 = sha256,
                assetType = WORKSPACE_HOOKS_ASSET_TYPE,
            )
            when (state) {
                WorkspaceTrustState.PENDING -> {
                    val entryId = trustStore.listAll(WorkspaceTrustState.PENDING)
                        .firstOrNull { it.workspaceRoot == trustRoot && it.relativePath == WORKSPACE_HOOKS_REL_PATH && it.assetType == WORKSPACE_HOOKS_ASSET_TYPE }
                        ?.id ?: sha256.take(12)
                    val notice = "检测到未信任的工作区命令钩子 `$WORKSPACE_HOOKS_REL_PATH`（id=`$entryId`），已暂停执行；发送 `/trust allow $entryId` 放行或 `/trust deny $entryId` 拒绝。"
                    return WorkspaceHookMountResult(0, pendingTrustId = entryId, notice = notice)
                }
                WorkspaceTrustState.DENIED -> return WorkspaceHookMountResult(0)
                WorkspaceTrustState.TRUSTED -> Unit
            }
        }
        val specs = WorkspaceHooksParser.parse(file.content)
        if (specs.isEmpty()) return WorkspaceHookMountResult(0)
        val executor = executorFactory(workspace) ?: return WorkspaceHookMountResult(0)
        val runScope = HookScope.Run(runId)
        val baseEnv = mapOf(
            "MIO_HOOK_SESSION_ID" to sessionId,
            "MIO_HOOK_RUN_ID" to runId,
            "MIO_HOOK_CWD" to workspace.cwd,
            "MIO_HOOK_WORKSPACE_ID" to workspace.config.workenvId,
        )
        var count = 0
        specs.forEachIndexed { idx, spec ->
            val hookId = "workspace.hook.${idx + 1}:${spec.event}"
            when (spec.event) {
                "turn.before", "turn.stopping", "turn.after", "turn.committed", "turn.error" -> {
                    registry.registerTurnHook(
                        hook = WorkspaceTurnCommandHook(hookId, spec, executor, baseEnv),
                        scope = runScope,
                    )
                    count++
                }
                else -> {
                    registry.registerStepHook(
                        id = hookId,
                        hook = WorkspaceStepCommandHook(hookId, spec, executor, baseEnv),
                        priority = spec.priority,
                        scope = runScope,
                    )
                    count++
                }
            }
        }
        return WorkspaceHookMountResult(mountedCount = count)
    }
}

private class WorkspaceTurnCommandHook(
    override val id: String,
    private val spec: WorkspaceHookSpec,
    private val executor: WorkspaceCommandExecutor,
    private val baseEnv: Map<String, String>,
) : TurnLifecycleHook {
    override val priority: Int get() = spec.priority
    override val committedExecutionMode: HookExecutionMode get() = HookExecutionMode.BACKGROUND

    override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
        if (spec.event != "turn.before") return TurnBeforeResult.PASS
        val payload = buildJsonObject {
            put("event", spec.event)
            put("sessionId", context.turn.sessionId)
            context.turn.runId?.let { put("runId", it) }
            put("assistantId", context.turn.assistant.id)
            put("assistantName", context.turn.assistant.name)
            put("modelId", context.turn.modelId)
            put("inputText", textOf(context.turn.input))
            put("promptAdditions", buildJsonArray { context.accumulatedPromptAdditions.forEach { add(JsonPrimitive(it)) } })
        }.toString()
        val outcome = runCommand(context.turn.reportActivity, "BEFORE_TURN", payload) ?: return TurnBeforeResult.PASS
        if (outcome.exit == EXIT_BLOCK) {
            val msg = outcome.output.trim().ifBlank { "工作区钩子阻断本轮（exit=2）" }
            return TurnBeforeResult.ShortCircuit(listOf(ChatMessagePart.Text(msg)))
        }
        if (outcome.exit != 0 || outcome.timedOut || outcome.error != null) return TurnBeforeResult.PASS
        val obj = parseJsonTail(outcome.output)
        if (obj == null) {
            val plain = outcome.output.trim()
            return if (plain.isNotEmpty()) TurnBeforeResult.Continue(promptAdditions = listOf(plain)) else TurnBeforeResult.PASS
        }
        if (obj.str("action") == "short_circuit") {
            val reply = obj.str("replyText") ?: obj.str("text") ?: ""
            return TurnBeforeResult.ShortCircuit(listOf(ChatMessagePart.Text(reply)))
        }
        val additions = obj.strList("promptAdditions")
        val materials = obj.strList("materialTexts").map { ChatMessagePart.Text(it) }
        val overrideInput = obj.str("overrideInputText")
        return if (additions.isEmpty() && materials.isEmpty() && overrideInput == null) TurnBeforeResult.PASS
        else TurnBeforeResult.Continue(promptAdditions = additions, materials = materials, overrideInputText = overrideInput)
    }

    override suspend fun onTurnStopping(context: TurnStoppingInput): TurnStoppingResult {
        if (spec.event != "turn.stopping") return TurnStoppingResult.AllowStop
        val payload = buildJsonObject {
            put("event", spec.event)
            put("sessionId", context.turn.sessionId)
            context.turn.runId?.let { put("runId", it) }
            put("step", context.step)
            put("continuationCount", context.continuationCount)
            put("lastAssistantText", context.lastAssistantText)
            put("toolCallCount", context.toolCallCount)
        }.toString()
        val outcome = runCommand(context.turn.reportActivity, "TURN_STOPPING", payload) ?: return TurnStoppingResult.AllowStop
        if (outcome.exit == EXIT_BLOCK) {
            val prompt = outcome.output.trim().ifBlank { "工作区检查未通过，请修复后重试。" }
            return TurnStoppingResult.Continue(prompt, reason = spec.label ?: id)
        }
        if (outcome.exit != 0 || outcome.timedOut || outcome.error != null) return TurnStoppingResult.AllowStop
        val obj = parseJsonTail(outcome.output) ?: return TurnStoppingResult.AllowStop
        if (obj.str("action") == "continue") {
            val prompt = obj.str("prompt").orEmpty().trim()
            if (prompt.isNotEmpty()) return TurnStoppingResult.Continue(prompt, reason = obj.str("reason") ?: spec.label)
        }
        return TurnStoppingResult.AllowStop
    }

    override suspend fun afterTurn(context: TurnAfterContext): TurnAfterResult {
        if (spec.event != "turn.after") return TurnAfterResult.Keep
        val payload = buildJsonObject {
            put("event", spec.event)
            put("sessionId", context.turn.sessionId)
            context.turn.runId?.let { put("runId", it) }
            put("replyText", textOf(context.candidate))
        }.toString()
        val outcome = runCommand(context.turn.reportActivity, "AFTER_TURN", payload) ?: return TurnAfterResult.Keep
        if (outcome.exit != 0 || outcome.timedOut || outcome.error != null) return TurnAfterResult.Keep
        val obj = parseJsonTail(outcome.output) ?: return TurnAfterResult.Keep
        return when (obj.str("action")) {
            "append" -> obj.str("text")?.takeIf(String::isNotEmpty)
                ?.let { TurnAfterResult.Append(listOf(ChatMessagePart.Text(it))) } ?: TurnAfterResult.Keep
            "replace" -> obj.str("text")
                ?.let { TurnAfterResult.Replace(listOf(ChatMessagePart.Text(it))) } ?: TurnAfterResult.Keep
            else -> TurnAfterResult.Keep
        }
    }

    override suspend fun onTurnCommittedAsync(context: TurnCommittedContext) {
        if (spec.event != "turn.committed") return
        val payload = buildJsonObject {
            put("event", spec.event)
            put("sessionId", context.sessionId)
            put("replyId", context.replyId)
            put("text", textOf(context.parts))
        }.toString()
        runCommand(null, "TURN_COMMITTED", payload)
    }

    override suspend fun onTurnError(context: TurnErrorContext) {
        if (spec.event != "turn.error") return
        val payload = buildJsonObject {
            put("event", spec.event)
            put("sessionId", context.turn.sessionId)
            put("aborted", context.aborted)
            put("error", context.error.message ?: context.error.javaClass.simpleName)
        }.toString()
        runCommand(null, "TURN_ERROR", payload)
    }

    private suspend fun runCommand(
        reportActivity: ((TurnActivity?) -> Unit)?,
        stage: String,
        stdin: String,
    ): WorkspaceCommandOutcome? {
        spec.label?.let { reportActivity?.invoke(TurnActivity(id, stage, it)) }
        return try {
            executor.execute(spec.command, spec.target, spec.timeoutMs, stdin, baseEnv + ("MIO_HOOK_EVENT" to spec.event))
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            MineLog.w(TAG, "workspace hook $id failed: ${t.message}")
            WorkspaceCommandOutcome(exit = -1, output = "", error = t.message ?: t.javaClass.simpleName)
        } finally {
            if (spec.label != null) reportActivity?.invoke(null)
        }
    }
}

private class WorkspaceStepCommandHook(
    private val id: String,
    private val spec: WorkspaceHookSpec,
    private val executor: WorkspaceCommandExecutor,
    private val baseEnv: Map<String, String>,
) : AgentHook {
    override val toolMatcher: String? get() = spec.matcher
    override val onError: HookErrorPolicy get() = spec.onError

    override suspend fun onPreStep(step: Int, messages: List<PromptMessage>): PreStepDecision {
        if (spec.event != "step.before") return PreStepDecision.Allow
        val payload = buildJsonObject { put("event", spec.event); put("step", step); put("messageCount", messages.size) }.toString()
        val outcome = exec(payload)
        if (outcome.exit == EXIT_BLOCK) return PreStepDecision.Reject(outcome.output.trim().ifBlank { "工作区钩子拦截（exit=2）" })
        if (failed(outcome)) return if (spec.onError == HookErrorPolicy.DENY) PreStepDecision.Reject(errMsg(outcome)) else PreStepDecision.Allow
        val obj = parseJsonTail(outcome.output)
        if (obj == null) {
            val plain = outcome.output.trim()
            return if (plain.isNotEmpty()) PreStepDecision.Continue(appendedMessages = listOf(PromptMessage(role = "system", texts = listOf(plain)))) else PreStepDecision.Allow
        }
        return when (obj.str("action")) {
            "reject", "deny", "block" -> PreStepDecision.Reject(obj.str("reason") ?: "工作区钩子拒绝")
            else -> {
                val extra = obj.strList("appendTexts") + listOfNotNull(obj.str("appendText"))
                if (extra.isEmpty()) PreStepDecision.Allow
                else PreStepDecision.Continue(appendedMessages = extra.map { PromptMessage(role = "system", texts = listOf(it)) })
            }
        }
    }

    override suspend fun onRequest(step: Int, model: String?): RequestDecision {
        if (spec.event != "request.before") return RequestDecision.Allow
        val payload = buildJsonObject { put("event", spec.event); put("step", step); model?.let { put("model", it) } }.toString()
        val outcome = exec(payload)
        if (outcome.exit == EXIT_BLOCK) return RequestDecision.Block(outcome.output.trim().ifBlank { "工作区钩子阻断请求（exit=2）" })
        if (failed(outcome)) return if (spec.onError == HookErrorPolicy.DENY) RequestDecision.Block(errMsg(outcome)) else RequestDecision.Allow
        val obj = parseJsonTail(outcome.output) ?: return RequestDecision.Allow
        return when (obj.str("action")) {
            "block", "deny" -> RequestDecision.Block(obj.str("reason") ?: "工作区钩子阻断请求")
            "modify" -> RequestDecision.Modify(
                modelId = obj.str("modelId"),
                temperature = obj["temperature"]?.jsonPrimitive?.floatOrNull,
                maxTokens = obj["maxTokens"]?.jsonPrimitive?.intOrNull,
            )
            else -> RequestDecision.Allow
        }
    }

    override suspend fun onRequestAfter(context: RequestAfterContext) {
        if (spec.event != "request.after") return
        val payload = buildJsonObject {
            put("event", spec.event); put("step", context.step); context.modelId?.let { put("modelId", it) }
            put("durationMs", context.durationMs); put("toolCallCount", context.toolCallCount)
        }.toString()
        exec(payload)
    }

    override suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision? {
        if (spec.event != "tool.before") return null
        val payload = buildJsonObject {
            put("event", spec.event); put("name", call.name); put("arguments", call.arguments); put("sessionId", call.sessionId)
        }.toString()
        val outcome = exec(payload, mapOf("MIO_TOOL_NAME" to call.name))
        if (outcome.exit == EXIT_BLOCK) return ToolGateDecision.Deny(outcome.output.trim().ifBlank { "工作区钩子拒绝工具调用（exit=2）" })
        if (failed(outcome)) return if (spec.onError == HookErrorPolicy.DENY) ToolGateDecision.Deny(errMsg(outcome)) else null
        val obj = parseJsonTail(outcome.output) ?: return null
        return when (obj.str("action")) {
            "deny", "block" -> ToolGateDecision.Deny(obj.str("reason") ?: "工作区钩子拒绝工具调用")
            "allow" -> ToolGateDecision.Allow
            "modify" -> ToolGateDecision.Modify(
                updatedArguments = obj["arguments"] as? JsonObject,
                additionalContexts = obj.strList("additionalContexts"),
                allow = obj["allow"]?.jsonPrimitive?.booleanOrNull == true,
            )
            else -> null
        }
    }

    override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent? {
        if (spec.event != "tool.after") return null
        val payload = buildJsonObject {
            put("event", spec.event); put("name", call.name); put("arguments", call.arguments)
            put("output", result.text); put("isError", result.isError); put("sessionId", call.sessionId)
        }.toString()
        val outcome = exec(payload, mapOf("MIO_TOOL_NAME" to call.name))
        if (failed(outcome)) return null
        val obj = parseJsonTail(outcome.output)
        if (obj == null) {
            val plain = outcome.output.trim()
            return if (plain.isNotEmpty()) result.copy(additionalContexts = result.additionalContexts + plain) else null
        }
        val newOutput = obj.str("output")
        val extra = obj.strList("additionalContexts")
        val newIsError = obj["isError"]?.jsonPrimitive?.booleanOrNull
        if (newOutput == null && extra.isEmpty() && newIsError == null) return null
        return result.copy(
            text = newOutput ?: result.text,
            isError = newIsError ?: result.isError,
            additionalContexts = result.additionalContexts + extra,
        )
    }

    override suspend fun onToolPostFailure(call: ToolCallContext, result: ToolResultContent): List<String> {
        if (spec.event != "tool.error") return emptyList()
        val payload = buildJsonObject {
            put("event", spec.event); put("name", call.name); put("output", result.text); put("sessionId", call.sessionId)
        }.toString()
        val outcome = exec(payload, mapOf("MIO_TOOL_NAME" to call.name))
        if (failed(outcome)) return emptyList()
        val obj = parseJsonTail(outcome.output)
        return obj?.strList("additionalContexts") ?: listOfNotNull(outcome.output.trim().takeIf(String::isNotEmpty))
    }

    override suspend fun onBeforeCompact(step: Int, messageCount: Int): CompactBeforeDecision {
        if (spec.event != "compact.before") return CompactBeforeDecision.Allow
        val payload = buildJsonObject { put("event", spec.event); put("step", step); put("messageCount", messageCount) }.toString()
        val outcome = exec(payload)
        if (failed(outcome)) return CompactBeforeDecision.Allow
        val obj = parseJsonTail(outcome.output) ?: return CompactBeforeDecision.Allow
        return when (obj.str("action")) {
            "skip" -> CompactBeforeDecision.Skip
            "modify" -> obj.str("instruction")?.takeIf(String::isNotBlank)
                ?.let { CompactBeforeDecision.Modify(it) } ?: CompactBeforeDecision.Allow
            else -> CompactBeforeDecision.Allow
        }
    }

    override suspend fun onCompactError(context: CompactErrorContext) {
        if (spec.event != "compact.error") return
        val payload = buildJsonObject {
            put("event", spec.event); put("step", context.step); put("error", context.error)
        }.toString()
        exec(payload)
    }

    override suspend fun onPermissionRequest(context: PermissionRequestContext): PermissionHookDecision {
        if (spec.event != "permission.request") return PermissionHookDecision.Pass
        val payload = buildJsonObject {
            put("event", spec.event); put("name", context.call.name); put("arguments", context.call.arguments)
            put("sessionId", context.call.sessionId)
        }.toString()
        val outcome = exec(payload, mapOf("MIO_TOOL_NAME" to context.call.name))
        if (outcome.exit == EXIT_BLOCK) return PermissionHookDecision.Deny(outcome.output.trim().ifBlank { "工作区审批钩子拒绝（exit=2）" })
        if (failed(outcome)) return if (spec.onError == HookErrorPolicy.DENY) PermissionHookDecision.Deny(errMsg(outcome)) else PermissionHookDecision.Pass
        val obj = parseJsonTail(outcome.output) ?: return PermissionHookDecision.Pass
        return when (obj.str("action")) {
            "deny", "block" -> PermissionHookDecision.Deny(obj.str("reason") ?: "工作区审批钩子拒绝")
            "allow" -> PermissionHookDecision.Allow
            else -> PermissionHookDecision.Pass
        }
    }

    private suspend fun exec(stdin: String, extraEnv: Map<String, String> = emptyMap()): WorkspaceCommandOutcome =
        try {
            executor.execute(spec.command, spec.target, spec.timeoutMs, stdin, baseEnv + ("MIO_HOOK_EVENT" to spec.event) + extraEnv)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            MineLog.w(TAG, "workspace step hook $id failed: ${t.message}")
            WorkspaceCommandOutcome(exit = -1, output = "", error = t.message ?: t.javaClass.simpleName)
        }

    private fun failed(outcome: WorkspaceCommandOutcome): Boolean =
        outcome.timedOut || outcome.error != null || (outcome.exit != 0 && outcome.exit != EXIT_BLOCK)

    private fun errMsg(outcome: WorkspaceCommandOutcome): String = when {
        outcome.timedOut -> "工作区钩子超时（>${spec.timeoutMs}ms）"
        outcome.error != null -> "工作区钩子执行失败：${outcome.error}"
        else -> outcome.output.trim().ifBlank { "工作区钩子异常退出（exit=${outcome.exit}）" }
    }
}

private val hookJson = Json { ignoreUnknownKeys = true }

internal fun parseJsonTail(raw: String): JsonObject? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("{")) {
        runCatching { hookJson.parseToJsonElement(trimmed).jsonObject }.getOrNull()?.let { return it }
    }
    val lastLine = trimmed.lineSequence().map(String::trim).lastOrNull { it.startsWith("{") && it.endsWith("}") }
        ?: return null
    return runCatching { hookJson.parseToJsonElement(lastLine).jsonObject }.getOrNull()
}

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.strList(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()

private fun textOf(parts: List<ChatMessagePart>): String =
    parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
