package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.*
import com.mine.minechat.core.domain.chat.ChainWindow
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
    private val forks: SessionForkRepository,
    private val ledger: AutomationDeliveryLedger,
    private val turns: Lazy<AutomationTurnPort>,
    private val notices: AutomationDeliverBus,
    private val effects: AutomationWindowEffects?,
) {
    private val locks = Array(64) { kotlinx.coroutines.sync.Mutex() }

    suspend fun dispatch(task: AutomationTask, sourceId: String?, threshold: Int?, trigger: AutomationDeliveryClaim?, replyId: String? = null,
        onChild: (String) -> Unit = {}) {
        val host = sourceId ?: if (task.anchorType == "SESSION") task.anchorId else task.recipe?.timerSessionId.orEmpty()
        val lock = locks[Math.floorMod((task.id to host).hashCode(), locks.size)]
        lock.lock()
        try {
            do {
                val pending = dispatchWindow(task, sourceId, threshold, trigger, replyId, onChild)
            } while (pending)
        } finally { lock.unlock() }
    }

    private suspend fun dispatchWindow(task: AutomationTask, sourceId: String?, threshold: Int?, trigger: AutomationDeliveryClaim?, replyId: String?, onChild: (String) -> Unit): Boolean {
        val recipe = requireNotNull(task.recipe)
        val manual = trigger is AutomationDeliveryClaim.Manual
        if ((!manual && !task.enabled) || !recipe.validFor(task)) return false
        val hostId = sourceId ?: if (task.anchorType == "SESSION") task.anchorId else recipe.timerSessionId
        val host = hostId.takeIf { it.isNotBlank() }?.let { sessions.getById(it) }
        val assistant = host?.assistantId.orEmpty()
        val branch = when {
            host == null -> emptyList()
            replyId != null -> messages.automationBranch(host.id, replyId)
            else -> messages.getTimeline(host.id).messages
        }
        val completed = ChainWindow.completedUserTurns(branch)
        val userTurns = completed.filter { it.role == ChatRole.User }
        val claimed = if (threshold != null && host != null) ledger.claimedUsers(task.id, host.id) else emptySet()
        val eligible = userTurns.filter { it.createdAt >= task.createdAt && it.id !in claimed }
        if (threshold != null && eligible.size < threshold) return false
        val counted = if (threshold != null) eligible.take(threshold) else emptyList()
        val triggerUser = counted.lastOrNull()?.id
        val claim = trigger ?: AutomationDeliveryClaim.Window(requireNotNull(sourceId), counted.map { it.id }, requireNotNull(threshold))
        val reply = triggerUser?.let { user ->
            completed.lastOrNull { it.role == ChatRole.Assistant && it.parentId == user }?.id
        }
        val end = if (reply == null) branch.size else branch.indexOfFirst { it.id == reply } + 1
        val inputBranch = branch.take(end)
        val chosen = when (recipe.history) {
            AutomationHistory.NONE -> emptyList()
            AutomationHistory.RECENT -> {
                val turns = ChainWindow.completedUserTurns(inputBranch)
                val ids = turns.filter { it.role == ChatRole.User }.takeLast(recipe.recentTurns).mapTo(hashSetOf()) { it.id }
                turns.filter { it.id in ids || it.parentId in ids }
            }
            AutomationHistory.EFFECTIVE -> ChainWindow.promptWindow(inputBranch)
        }
        val target = "session:$hostId"
        val key = when (trigger) {
            is AutomationDeliveryClaim.Manual -> "manual:${trigger.id}"
            is AutomationDeliveryClaim.Scheduled -> "time:${task.nextFireAt}"
            else -> "round:$hostId:$triggerUser"
        }
        val now = System.currentTimeMillis()
        val base = host?.let { tasks.observeConfigBase("SESSION", it.id).first() }
        val config = base?.let {
            val defaults = if (task.action == AutomationAction.MEMORY_CONSOLIDATE) AgentConfigResolver.legacyMemoryDefaults(it) else it
            AgentConfigResolver.automation(defaults, task.id, task.bindingOverrides)
        }
        val transactional = host != null && chosen.isNotEmpty() &&
            config?.values?.let { effects?.applies(it) } == true
        val excluded = if (transactional) effects!!.excludedSources(requireNotNull(host).id) else emptySet()
        val window = chosen.filterNot { it.id in excluded || it.parentId in excluded }
        val snapshot = config?.let { DispatchSnapshot(it, recipe, transactional) }
        val error = when {
            host == null || host.sessionType != SessionType.MAIN || !task.appliesTo(host.id, host.assistantId) -> "来源主会话已失效"
            assistant.isBlank() || assistants.getById(assistant) == null -> "执行助手已不存在"
            config == null || config.values.presetId.isBlank() || presets?.getById(config.values.presetId) == null -> "执行目标缺少有效预设"
            else -> null
        }
        val draft = AutomationRun(taskId = task.id, startedAt = now, triggerKey = key, logicalTarget = target,
            sourceSessionId = host?.id, sourceReplyId = reply, ruleVersion = task.updatedAt, inputIds = window.map { it.id },
            configSnapshot = snapshot?.let { Json.encodeToString(it) },
            kernelRunId = if (error == null) UUID.randomUUID().toString() else null,
            status = if (error == null) AutomationRunStatus.RUNNING else AutomationRunStatus.SKIPPED,
            finishedAt = if (error == null) null else now, error = error)
        val id = ledger.begin(task, claim, draft) ?: return false
        val pending = threshold != null && eligible.size - counted.size >= threshold
        if (error != null) {
            if (manual) throw IllegalStateException(error)
            return pending
        }
        val actualConfig = requireNotNull(config)
        val executionId = UUID.randomUUID().toString()
        var run = draft.copy(id = id)
        val status = try {
            val parent = requireNotNull(host)
            val session = ChatSession(executionId, title = task.title, assistantId = parent.assistantId,
                parentSessionId = parent.id, depth = parent.depth + 1, sessionType = SessionType.SUBAGENT)
            val baseline = AgentConfigResolver.forDelegation(actualConfig.values)
            sessions.createWithBaseline(session, actualConfig.copy(values = baseline),
                AgentConfigSource(AgentConfigScope.AUTOMATION, task.id))
            ledger.setTarget(id, executionId)
            run = run.copy(sessionId = executionId)
            forks.forkWindow(parent.id, executionId, run.inputIds, requireComplete = true)
            onChild(executionId)
            val delivery = AutomationDelivery(requireNotNull(run.kernelRunId), task.id, executionId, recipe.userInput, useFrozenConfig = true, manual = manual)
            val result = if (transactional) {
                effects!!.execute(executionId, requireNotNull(host).id, assistant, window) { turns.value.submit(delivery) }
            } else turns.value.submit(delivery)
            complete(run, requireNotNull(snapshot), result)
        } catch (e: CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { settle(run, AutomationDeliveryResult(AutomationRunStatus.FAILED, "CANCELLED")) }
            throw e
        } catch (e: Exception) {
            AutomationDeliveryResult(AutomationRunStatus.FAILED, e.message ?: "任务执行失败")
        }
        settle(run, status)
        if (manual && status.status != AutomationRunStatus.COMPLETED) error(status.reason ?: "派发失败")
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
        if (snapshot.transactionalWindow && effects?.committed(execution) != true) {
            return AutomationDeliveryResult(AutomationRunStatus.FAILED, "记忆变更未提交")
        }
        if (snapshot.recipe.mode == DispatchMode.RETURN_TO_PARENT) {
            val parts = result.resultMessageId?.let { messages.messageVersion(it) }?.parts.orEmpty()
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
