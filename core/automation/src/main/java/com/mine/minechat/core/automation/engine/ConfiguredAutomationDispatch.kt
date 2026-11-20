package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.*
import com.mine.minechat.core.domain.consolidation.completedMemoryConversation
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.*
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

internal class ConfiguredAutomationDispatch(
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val messages: MessageRepository,
    private val presets: PresetRepository?,
    private val tasks: AutomationRepository,
    private val ledger: AutomationDeliveryLedger,
    private val turns: Lazy<AutomationTurnPort>,
    private val notices: AutomationDeliverBus,
    private val effects: AutomationWindowEffects?,
) {
    private val locks = Array(64) { kotlinx.coroutines.sync.Mutex() }

    suspend fun dispatch(task: AutomationTask, sourceId: String?, threshold: Int?, due: AutomationDeliveryClaim.Scheduled?, replyId: String? = null) {
        val host = sourceId ?: if (task.anchorType == "SESSION") task.anchorId else task.recipe?.timerSessionId.orEmpty()
        val lock = locks[Math.floorMod((task.id to host).hashCode(), locks.size)]
        lock.lock()
        try {
            do {
                val pending = dispatchWindow(task, sourceId, threshold, due, replyId)
            } while (pending)
        } finally { lock.unlock() }
    }

    private suspend fun dispatchWindow(task: AutomationTask, sourceId: String?, threshold: Int?, due: AutomationDeliveryClaim.Scheduled?, replyId: String?): Boolean {
        val recipe = requireNotNull(task.recipe)
        if (!task.enabled || !recipe.validFor(task)) return false
        val hostId = sourceId ?: if (task.anchorType == "SESSION") task.anchorId else recipe.timerSessionId
        val host = hostId.takeIf { it.isNotBlank() }?.let { sessions.getById(it) }
        val assistant = if (recipe.mode == DispatchMode.NEW_CHAT) {
            recipe.targetAssistantId.ifBlank { host?.assistantId ?: task.anchorId.takeIf { task.anchorType == "ASSISTANT" }.orEmpty() }
        } else host?.assistantId.orEmpty()
        val completed = host?.let {
            val branch = if (replyId != null) messages.automationBranch(it.id, replyId) else messages.getTimeline(it.id).messages
            completedMemoryConversation(branch)
        }.orEmpty()
        val userTurns = completed.filter { it.role == ChatRole.User }
        val state = host?.let { ledger.window(task.id, it.id) } ?: AutomationWindowState()
        val eligible = userTurns.filter { it.createdAt >= task.createdAt && it.id !in state.claimed }
        if (threshold != null && eligible.size < threshold) return false
        val counted = if (threshold != null) eligible.take(threshold) else emptyList()
        val triggerUser = counted.lastOrNull()?.id
        val claim = due ?: AutomationDeliveryClaim.Window(requireNotNull(sourceId), counted.map { it.id }, requireNotNull(threshold))
        val reply = if (due == null) completed.lastOrNull { it.role == ChatRole.Assistant && it.parentId == triggerUser }?.id else null
        val inputBranch = if (reply != null) completed.takeWhile { it.id != reply } + completed.first { it.id == reply } else completed
        val chosen = when (recipe.input) {
            AutomationInput.INSTRUCTION -> emptyList()
            AutomationInput.TRIGGER_TURN -> completed.filter { it.id == triggerUser || it.id == reply }
            AutomationInput.RECENT -> {
                val ids = inputBranch.filter { it.role == ChatRole.User }.takeLast(recipe.recentTurns).map { it.id }.toSet()
                inputBranch.filter { it.id in ids || it.parentId in ids }
            }
            AutomationInput.INCREMENTAL -> inputBranch.filterNot { it.id in state.consumed }
        }
        val target = if (recipe.mode == DispatchMode.NEW_CHAT) "assistant:$assistant" else "session:$hostId"
        val key = if (due != null) "time:${task.nextFireAt}" else "round:$hostId:$triggerUser"
        val now = System.currentTimeMillis()
        val base = if (recipe.mode == DispatchMode.NEW_CHAT) tasks.observeConfigBase("ASSISTANT", assistant).first()
            else host?.let { tasks.observeConfigBase("SESSION", it.id).first() }
        val config = base?.let { AgentConfigResolver.automation(it, task.id, task.bindingOverrides) }
        val transactional = recipe.mode != DispatchMode.NEW_CHAT && host != null && chosen.isNotEmpty() &&
            config?.values?.let { effects?.applies(it) } == true
        val excluded = if (transactional) effects!!.excludedSources(requireNotNull(host).id) else emptySet()
        val window = chosen.filterNot { it.id in excluded || it.parentId in excluded }
        val snapshot = config?.let { DispatchSnapshot(it, recipe, transactional) }
        val error = when {
            hostId.isNotEmpty() && (host == null || host.sessionType != SessionType.MAIN || !task.appliesTo(host.id, host.assistantId)) -> "来源主会话已失效"
            assistant.isBlank() || assistants.getById(assistant) == null -> "执行助手已不存在"
            config == null || config.values.presetId.isBlank() || presets?.getById(config.values.presetId) == null -> "执行目标缺少有效预设"
            recipe.input != AutomationInput.INSTRUCTION && window.isEmpty() -> "没有可处理的输入"
            recipe.requireWindowCommit && !transactional -> "任务要求确认输入，请绑定支持批次提交的工具"
            else -> null
        }
        val draft = AutomationRun(taskId = task.id, startedAt = now, triggerKey = key, logicalTarget = target,
            sourceSessionId = host?.id, sourceReplyId = reply, ruleVersion = task.updatedAt, inputIds = window.map { it.id },
            configSnapshot = snapshot?.let { Json.encodeToString(it) },
            kernelRunId = if (error == null) UUID.randomUUID().toString() else null,
            status = if (error == null) AutomationRunStatus.RUNNING else AutomationRunStatus.SKIPPED,
            finishedAt = if (error == null) null else now, error = error)
        val id = ledger.begin(task, claim, listOf(draft)).singleOrNull() ?: return false
        val pending = threshold != null && eligible.size - counted.size >= threshold
        if (error != null) return pending
        val actualConfig = requireNotNull(config)
        val executionId = UUID.randomUUID().toString()
        var run = draft.copy(id = id)
        val status = try {
            val cross = recipe.mode == DispatchMode.NEW_CHAT
            val session = ChatSession(executionId, title = task.title, assistantId = assistant,
                parentSessionId = host?.id.takeUnless { cross }, depth = if (cross) 0 else (host?.depth ?: 0) + 1,
                sessionType = if (cross) SessionType.MAIN else SessionType.AUTO)
            val baseline = if (cross) actualConfig.values.copy(runMode = RunMode.FREE) else AgentConfigResolver.forDelegation(actualConfig.values)
            sessions.createWithBaseline(session, actualConfig.copy(values = baseline),
                AgentConfigSource(AgentConfigScope.AUTOMATION, task.id))
            ledger.setTarget(id, executionId)
            run = run.copy(sessionId = executionId)
            val materials = buildList {
                for (message in window) {
                    add(ChatMessagePart.Text("\n[${message.id}] ${message.role.name}\n"))
                    addAll(message.parts.filter { it is ChatMessagePart.Text || it is ChatMessagePart.Document ||
                        it is ChatMessagePart.Image || it is ChatMessagePart.Deliverable })
                }
            }
            val delivery = AutomationDelivery(requireNotNull(run.kernelRunId), task.id, executionId, recipe.instruction, true, materials)
            val result = if (transactional) {
                effects!!.execute(executionId, requireNotNull(host).id, assistant, window,
                    requireRead = recipe.requireWindowCommit) { turns.value.submit(delivery) }
            } else turns.value.submit(delivery)
            complete(run, requireNotNull(snapshot), result)
        } catch (e: CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { settle(run, AutomationDeliveryResult(AutomationRunStatus.FAILED, "CANCELLED")) }
            throw e
        } catch (e: Exception) {
            AutomationDeliveryResult(AutomationRunStatus.FAILED, e.message ?: "任务执行失败")
        }
        settle(run, status)
        return pending
    }

    suspend fun recover(run: AutomationRun, result: AutomationDeliveryResult): AutomationDeliveryResult {
        if (result.status != AutomationRunStatus.COMPLETED) return result
        val snapshot = run.configSnapshot?.let { Json.decodeFromString<DispatchSnapshot>(it) }
            ?: return AutomationDeliveryResult(AutomationRunStatus.FAILED, "缺少派发配置")
        return complete(run, snapshot, result)
    }

    private suspend fun complete(run: AutomationRun, snapshot: DispatchSnapshot, result: AutomationDeliveryResult): AutomationDeliveryResult {
        if (result.status != AutomationRunStatus.COMPLETED) return result
        val execution = run.sessionId ?: return AutomationDeliveryResult(AutomationRunStatus.FAILED, "缺少执行会话")
        if (snapshot.transactionalWindow && effects?.committed(execution, run.inputIds) != true) {
            return AutomationDeliveryResult(AutomationRunStatus.FAILED, "事务未提交，输入保留至下次整理")
        }
        if (snapshot.recipe.mode == DispatchMode.RETURN_TO_PARENT) {
            val parts = messages.getTimeline(execution).messages.lastOrNull { it.role == ChatRole.Assistant }?.parts.orEmpty()
            val sid = requireNotNull(run.sourceSessionId)
            if (parts.isEmpty() || !messages.deliverAutomationReceipt(sid, run.sourceReplyId, requireNotNull(run.kernelRunId), parts)) {
                return AutomationDeliveryResult(AutomationRunStatus.FAILED, "宿主未能接收任务回执")
            }
            notices.resultSaved(sid)
        }
        return result
    }

    private suspend fun settle(run: AutomationRun, result: AutomationDeliveryResult) {
        val now = System.currentTimeMillis()
        ledger.finish(run.copy(status = result.status, error = result.reason, finishedAt = now, durationMs = now - run.startedAt))
    }
}
