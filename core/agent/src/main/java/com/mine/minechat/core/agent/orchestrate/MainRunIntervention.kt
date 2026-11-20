package com.mine.minechat.core.agent.orchestrate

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
    input: List<ChatMessagePart>,
    private val execute: suspend (RunActionBinding, JsonObject) -> ActionValue,
) {
    init { stages.validateInterventions() }
    private val outputs = mutableMapOf("run.input" to ActionValue.parts(input))
    var materials: List<ChatMessagePart> = emptyList()
        private set

    suspend fun begin(): List<ChatMessagePart>? {
        val stage = stages.find { it.phase == RunPhase.BEFORE_MAIN } ?: return null
        val result = runStage(stage)
        materials = stage.materials.flatMap { outputs.getValue(it).parts }
        return result
    }

    suspend fun finish(candidate: List<ChatMessagePart>): List<ChatMessagePart> {
        val stage = stages.find { it.phase == RunPhase.BEFORE_COMMIT } ?: return candidate
        outputs["run.reply"] = ActionValue.parts(candidate)
        return runStage(stage) ?: candidate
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
