package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.model.*
import kotlinx.serialization.json.*
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Frozen at the top-level send or regenerate entry. Nested generation never opens another plan. */
class MainInterventionPlan(val stages: List<RunIntervention>, val runId: String?) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MainInterventionPlan>
}

data class ActionValue(val value: JsonElement, val parts: List<ChatMessagePart>) {
    companion object {
        fun parts(parts: List<ChatMessagePart>): ActionValue {
            val value = if (parts.size == 1 && parts.single() is ChatMessagePart.Text)
                JsonPrimitive((parts.single() as ChatMessagePart.Text).content)
            else Json.encodeToJsonElement(parts)
            return ActionValue(value, parts)
        }

        fun tool(result: ToolResultContent): ActionValue {
            check(!result.isError) { result.text }
            val parts = buildList {
                if (result.text.isNotBlank()) add(ChatMessagePart.Text(result.text))
                result.images.forEach { add(ChatMessagePart.Image(it)) }
                addAll(result.deliverables)
            }
            val json = runCatching { Json.parseToJsonElement(result.text) }.getOrElse { JsonPrimitive(result.text) }
            val value = if (result.images.isEmpty() && result.deliverables.isEmpty()) json else buildJsonObject {
                put("data", json)
                put("parts", Json.encodeToJsonElement(parts))
            }
            return ActionValue(value, parts)
        }
    }
}

class MainRunIntervention(
    private val stages: List<RunIntervention>,
    private val input: List<ChatMessagePart>,
    private val history: List<ChatMessage> = emptyList(),
    private val executeStep: suspend (RunPhase, InterventionStep, List<ChatMessage>, List<ChatMessagePart>) -> List<ChatMessagePart> =
        { _, _, _, _ -> error("步骤执行器未连接") },
    private val execute: suspend (RunActionBinding, JsonObject) -> ActionValue,
) {
    init { stages.validateInterventions() }
    private val outputs = mutableMapOf("run.input" to ActionValue.parts(input))
    var materials: List<ChatMessagePart> = emptyList()
        private set

    private val products = mutableListOf<ChatMessagePart>()
    private var preparedAttachments: List<ChatMessagePart> = emptyList()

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
            val result = executeStep(stage.phase, step, branch, parts)
            products += result
            if (step.updateReply) reply = result + reply.orEmpty().filter { it.isInterventionAttachment() && it !in result }
        }
        return reply
    }

    suspend fun begin(): List<ChatMessagePart>? {
        val stage = stages.find { it.phase == RunPhase.BEFORE_MAIN } ?: return null
        val result = runStage(stage)
        products += stage.materials.flatMap { outputs.getValue(it).parts }
        val firstStepProduct = products.size
        steps(stage, null)
        preparedAttachments = products.drop(firstStepProduct).filter { it.isInterventionAttachment() }.distinct()
        materials = products.toList()
        return result
    }

    suspend fun finish(candidate: List<ChatMessagePart>): List<ChatMessagePart> {
        val withFiles = candidate + preparedAttachments.filterNot { it in candidate }
        val stage = stages.find { it.phase == RunPhase.BEFORE_COMMIT } ?: return withFiles
        outputs["run.reply"] = ActionValue.parts(withFiles)
        return steps(stage, runStage(stage) ?: withFiles).orEmpty()
    }

    private suspend fun runStage(stage: RunIntervention): List<ChatMessagePart>? {
        for (binding in stage.actions.filter { it.enabled }) {
            outputs[binding.output] = execute(binding, resolve(binding.input).jsonObject)
        }
        return stage.result?.let { name ->
            outputs.getValue(name).parts.also { require(it.isNotEmpty()) { "动作没有可提交的结果：$name" } }
        }
    }

    private fun resolve(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> JsonObject(value.mapValues { resolve(it.value) })
        is JsonArray -> JsonArray(value.map(::resolve))
        is JsonPrimitive -> if (value.isString && value.content.startsWith('$')) {
            outputs.getValue(value.content.drop(1)).value
        } else value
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
