package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class DispatchMode { RETURN_TO_PARENT, SILENT }

@Serializable
data class DispatchSnapshot(val config: AgentConfigBaseline, val recipe: AutomationRecipe, val transactionalWindow: Boolean)

@Serializable
enum class AutomationInput { INSTRUCTION, TRIGGER_TURN, RECENT, INCREMENTAL }

@Serializable
data class AutomationRecipe(
    val instruction: String = "",
    val mode: DispatchMode? = null,
    val input: AutomationInput = AutomationInput.INSTRUCTION,
    val recentTurns: Int = 1,
    val requireWindowCommit: Boolean = false,
    val timerSessionId: String = "",
) {
    fun validFor(task: AutomationTask): Boolean {
        if (mode == null || instruction.isBlank() || recentTurns < 1 || task.triggers.isEmpty()) return false
        if (task.triggers.filterIsInstance<AutomationTrigger.Rounds>().any { it.everyNTurns <= 0 }) return false
        if (requireWindowCommit && input != AutomationInput.INCREMENTAL) return false
        if (!task.hasTimeTrigger()) return true
        if (input == AutomationInput.TRIGGER_TURN) return false
        return if (task.anchorType == "SESSION") task.anchorId.isNotBlank() else timerSessionId.isNotBlank()
    }
}
