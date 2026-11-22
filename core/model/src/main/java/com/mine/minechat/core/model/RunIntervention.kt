package com.mine.minechat.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
enum class RunPhase { BEFORE_MAIN, BEFORE_COMMIT }

@Serializable
enum class StepContext { CURRENT, RECENT, BRANCH, REPLY, MESSAGES, NONE }

val INTERVENTION_MESSAGE_COUNTS = 1..30

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class InterventionStep(
    val id: String,
    val instruction: String = "",
    val enabled: Boolean = true,
    val presetId: String = "",
    val modelId: String = "",
    val context: StepContext = StepContext.CURRENT,
    val recentTurns: Int = 3,
    val toolNames: Set<String>? = null,
    val updateReply: Boolean = false,
    val messageCount: Int = 1,
    val toolGroups: List<String>? = null,
    val listPosition: Int? = null,
) {
    // 旧步骤可能保存过更大的窗口，列表、滚轮与实际执行共用同一个条数。
    val effectiveMessageCount: Int get() = messageCount.coerceIn(INTERVENTION_MESSAGE_COUNTS)
}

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
    val steps: List<InterventionStep> = emptyList(),
) {
    val hasLegacyActions get() = actions.isNotEmpty() || materials.isNotEmpty() || result != null
}

fun List<RunIntervention>.validateInterventions() {
    require(distinctBy { it.phase }.size == size) { "同一阶段只能配置一次" }
    val ids = mutableSetOf<String>()
    for (stage in this) for (step in stage.steps) {
        require(ids.add(step.id) && step.id.isNotBlank()) { "步骤标识重复或缺失" }
        require(step.context != StepContext.RECENT || step.recentTurns > 0) { "最近轮数至少为 1" }
        require(stage.phase == RunPhase.BEFORE_COMMIT || (step.context != StepContext.REPLY && !step.updateReply)) {
            "主回复提交前才能读取或更新候选回复"
        }
        require(step.context != StepContext.MESSAGES || step.messageCount > 0) { "消息条数至少为 1" }
    }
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
