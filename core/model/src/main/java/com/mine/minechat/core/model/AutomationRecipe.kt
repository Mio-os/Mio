package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class DispatchMode { RETURN_TO_PARENT, SILENT, NEW_CHAT }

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
    val targetAssistantId: String = "",
) {
    fun validFor(task: AutomationTask): Boolean {
        if (mode == null || instruction.isBlank() || recentTurns < 1 || task.triggers.isEmpty()) return false
        if (task.triggers.filterIsInstance<AutomationTrigger.Rounds>().any { it.everyNTurns <= 0 }) return false
        if (requireWindowCommit && (mode == DispatchMode.NEW_CHAT || input != AutomationInput.INCREMENTAL)) return false
        if (!task.hasTimeTrigger()) return true
        if (input == AutomationInput.TRIGGER_TURN) return false
        val host = task.anchorType == "SESSION" || timerSessionId.isNotBlank()
        if (mode != DispatchMode.NEW_CHAT || input != AutomationInput.INSTRUCTION) return host
        return host || targetAssistantId.isNotBlank() || task.anchorType == "ASSISTANT"
    }
}
