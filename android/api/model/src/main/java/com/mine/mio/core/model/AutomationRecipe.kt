package com.mine.mio.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class DispatchMode { RETURN_TO_PARENT, SILENT }

@Serializable
data class DispatchSnapshot(
    val config: AgentConfigBaseline,
    val recipe: AutomationRecipe,
    val transactionalWindow: Boolean = false,
)

@Serializable
enum class AutomationHistory { NONE, RECENT, EFFECTIVE }

@Serializable
data class AutomationRecipe(
    val userInput: String = "",
    val mode: DispatchMode? = null,
    val history: AutomationHistory = AutomationHistory.NONE,
    val recentTurns: Int = 1,
    val timerSessionId: String = "",
) {
    fun validFor(task: AutomationTask): Boolean {
        if (mode == null || userInput.isBlank() || recentTurns < 1 || task.triggers.isEmpty()) return false
        if (task.triggers.filterIsInstance<AutomationTrigger.Rounds>().any { it.everyNTurns <= 0 }) return false
        if (!task.hasTimeTrigger()) return true
        return if (task.anchorType == "SESSION") task.anchorId.isNotBlank() else timerSessionId.isNotBlank()
    }
}
