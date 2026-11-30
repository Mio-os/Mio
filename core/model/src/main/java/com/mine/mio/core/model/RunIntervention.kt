package com.mine.mio.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
enum class RunPhase { BEFORE_MAIN, BEFORE_COMMIT }

@Serializable
enum class StepContext { CURRENT, RECENT, BRANCH, REPLY, MESSAGES, NONE }

@Serializable
enum class StepReplyAction { NONE, APPEND, REPLACE }

val INTERVENTION_MESSAGE_COUNTS = 1..30

@Serializable
data class InterventionStep(
    val id: String,
    val enabled: Boolean = true,
    val presetId: String = "",
    val modelId: String = "",
    val context: StepContext = StepContext.CURRENT,
    val recentTurns: Int = 3,
    val messageCount: Int = 1,
    val toolGroups: List<String>? = null,
    val listPosition: Int? = null,
    val replyAction: StepReplyAction = StepReplyAction.NONE,
) {
    val effectiveMessageCount: Int get() = messageCount.coerceIn(INTERVENTION_MESSAGE_COUNTS)
}

@Serializable
data class RunIntervention(
    val phase: RunPhase,
    val steps: List<InterventionStep> = emptyList(),
)

fun List<RunIntervention>.validateInterventions() {
    require(distinctBy { it.phase }.size == size) { "同一阶段只能配置一次" }
    val ids = mutableSetOf<String>()
    for (stage in this) for (step in stage.steps) {
        require(ids.add(step.id) && step.id.isNotBlank()) { "步骤标识重复或缺失" }
        require(step.context != StepContext.RECENT || step.recentTurns > 0) { "最近轮数至少为 1" }
        require(stage.phase == RunPhase.BEFORE_COMMIT || (step.context != StepContext.REPLY && step.replyAction == StepReplyAction.NONE)) {
            "主回复提交前才能读取或更新候选回复"
        }
        require(step.context != StepContext.MESSAGES || step.messageCount > 0) { "消息条数至少为 1" }
    }
}
