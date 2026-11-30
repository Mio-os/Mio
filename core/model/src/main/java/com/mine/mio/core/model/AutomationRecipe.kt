package com.mine.mio.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
enum class DispatchMode { RETURN_TO_PARENT, SILENT }

@Serializable
data class DispatchSnapshot(
    val config: AgentConfigBaseline,
    @Serializable(with = StoredAutomationRecipe::class) val recipe: AutomationRecipe,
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

fun memoryConsolidationRecipe() = AutomationRecipe(
    userInput = "根据来源对话整理会话、助手和全局记忆。先读已有文件，写入时用历史消息的序号标明来源，从 1 开始。",
    mode = DispatchMode.SILENT,
    history = AutomationHistory.RECENT,
    recentTurns = 6,
)

// 已保存的模板与在飞运行快照使用同一解码入口。新写入只包含当前字段。
object StoredAutomationRecipe : JsonTransformingSerializer<AutomationRecipe>(AutomationRecipe.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        val fields = element.jsonObject
        if ("instruction" !in fields && "input" !in fields && "requireWindowCommit" !in fields) return element
        val updated = fields.toMutableMap()
        val oldText = updated.remove("instruction")
        val oldInput = updated.remove("input")?.jsonPrimitive?.content
        updated.remove("requireWindowCommit")
        if (oldText != null) updated["userInput"] = if (oldInput == "INCREMENTAL" &&
            oldText.jsonPrimitive.content == "根据来源消息整理和核对会话、助手和全局记忆。先读取现有文件，用原消息 ID 标明来源。"
        ) JsonPrimitive(memoryConsolidationRecipe().userInput) else oldText
        when (oldInput) {
            "TRIGGER_TURN", "INCREMENTAL" -> {
                updated["history"] = JsonPrimitive(AutomationHistory.RECENT.name)
                updated["recentTurns"] = JsonPrimitive(if (oldInput == "TRIGGER_TURN") 1 else 6)
            }
            "RECENT" -> updated["history"] = JsonPrimitive(AutomationHistory.RECENT.name)
            null, "INSTRUCTION" -> Unit
            else -> error("未知的旧版自动化输入范围 $oldInput")
        }
        return JsonObject(updated)
    }
}
