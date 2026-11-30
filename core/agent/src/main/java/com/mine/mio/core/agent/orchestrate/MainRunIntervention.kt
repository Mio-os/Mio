package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.model.*
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Frozen at the top-level send or regenerate entry. Nested generation never opens another plan. */
class MainInterventionPlan(val stages: List<RunIntervention>, val runId: String?) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MainInterventionPlan>
}

class MainRunIntervention(
    private val stages: List<RunIntervention>,
    private val input: List<ChatMessagePart>,
    private val history: List<ChatMessage> = emptyList(),
    private val executeStep: suspend (RunPhase, InterventionStep, List<ChatMessage>, List<ChatMessagePart>) -> List<ChatMessagePart> =
        { _, _, _, _ -> error("步骤执行器未连接") },
    private val onActivity: (RunPhase, String?) -> Unit = { _, _ -> },
) {
    init { stages.validateInterventions() }
    var materials: List<ChatMessagePart> = emptyList()
        private set

    private val products = mutableListOf<ChatMessagePart>()
    internal var preparedAttachments: List<ChatMessagePart> = emptyList()
        private set

    private suspend fun steps(stage: RunIntervention, initialReply: List<ChatMessagePart>?): List<ChatMessagePart>? {
        var reply = initialReply
        for (step in stage.steps.filter { it.enabled }) {
            val branch = when (step.context) {
                StepContext.BRANCH -> history
                // The step runner appends this turn as one user message after the selected history.
                StepContext.MESSAGES -> history.takeLast(step.effectiveMessageCount - 1)
                StepContext.RECENT -> {
                    val complete = ChainWindow.completedUserTurns(history)
                    val first = complete.filter { it.role == ChatRole.User }.takeLast(step.recentTurns).firstOrNull()
                    if (first == null) emptyList() else complete.dropWhile { it.id != first.id }
                }
                else -> emptyList()
            }
            val parts = when (step.context) {
                StepContext.NONE -> emptyList()
                StepContext.REPLY -> reply.orEmpty()
                else -> input + products + reply.orEmpty()
            }
            val label = step.instruction.trim().take(24).ifBlank {
                if (stage.phase == RunPhase.BEFORE_MAIN) "前置干预" else "后置干预"
            }
            onActivity(stage.phase, label)
            val result = try {
                executeStep(stage.phase, step, branch, parts)
            } finally {
                onActivity(stage.phase, null)
            }
            products += result
            when (step.effectiveReplyAction) {
                StepReplyAction.REPLACE -> reply = result + reply.orEmpty().filter { it.isInterventionAttachment() && it !in result }
                StepReplyAction.APPEND -> {
                    val existing = reply.orEmpty()
                    reply = existing + result.filterNot { it in existing }
                }
                StepReplyAction.NONE -> Unit
            }
        }
        return reply
    }

    suspend fun begin() {
        val stage = stages.find { it.phase == RunPhase.BEFORE_MAIN } ?: return
        steps(stage, null)
        preparedAttachments = products.filter { it.isInterventionAttachment() }.distinct()
        materials = products.toList()
    }

    suspend fun finish(candidate: List<ChatMessagePart>): List<ChatMessagePart> {
        val withFiles = candidate + preparedAttachments.filterNot { it in candidate }
        val stage = stages.find { it.phase == RunPhase.BEFORE_COMMIT } ?: return withFiles
        return steps(stage, withFiles).orEmpty()
    }
}

internal fun ChatMessagePart.isInterventionAttachment() =
    this is ChatMessagePart.Image || this is ChatMessagePart.Document || this is ChatMessagePart.Deliverable

internal fun List<ChatMessagePart>.forInterventionModel(model: ModelInfo): List<ChatMessagePart> = map { part ->
    when {
        part is ChatMessagePart.Image && Modality.IMAGE !in model.inputModalities -> ChatMessagePart.Text("图片：${part.url}")
        part is ChatMessagePart.Deliverable -> ChatMessagePart.Text("交付文件：${part.description} ${part.path}")
        else -> part
    }
}
