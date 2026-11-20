package com.mine.minechat.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
enum class RunPhase { BEFORE_MAIN, BEFORE_COMMIT }

@Serializable
data class RunActionBinding(
    val action: String,
    val output: String,
    val input: JsonObject = JsonObject(emptyMap()),
    val enabled: Boolean = true,
)

@Serializable
data class RunIntervention(
    val phase: RunPhase,
    val actions: List<RunActionBinding> = emptyList(),
    val materials: List<String> = emptyList(),
    val result: String? = null,
)

fun List<RunIntervention>.validateInterventions() {
    require(distinctBy { it.phase }.size == size) { "同一阶段只能配置一次" }
    val names = mutableSetOf("run.input")
    for (stage in sortedBy { it.phase.ordinal }) {
        if (stage.phase == RunPhase.BEFORE_COMMIT) names += "run.reply"
        for (binding in stage.actions.filter { it.enabled }) {
            require(binding.action.isNotBlank()) { "请选择动作" }
            binding.input.references().forEach { require(it in names) { "未定义的输入：$it" } }
            require(binding.output.isNotBlank() && !binding.output.startsWith("run.") && names.add(binding.output)) {
                "输出名为空、重复或占用了 run 命名空间：${binding.output}"
            }
        }
        (stage.materials + listOfNotNull(stage.result)).forEach {
            require(it in names) { "未定义的输出：$it" }
        }
    }
}

private fun JsonElement.references(): List<String> = when (this) {
    is JsonObject -> values.flatMap { it.references() }
    is JsonArray -> flatMap { it.references() }
    is JsonPrimitive -> listOfNotNull(content.takeIf { isString && it.startsWith('$') }?.drop(1))
}
