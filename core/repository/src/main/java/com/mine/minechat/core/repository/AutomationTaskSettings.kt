package com.mine.minechat.core.repository

import com.mine.minechat.core.model.AFTER_RUN_IMAGE_TASK_ID
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationPosition
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.BEFORE_RUN_KNOWLEDGE_TASK_ID
import com.mine.minechat.core.model.MEMORY_CONSOLIDATION_TASK_ID
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
internal data class TaskSettings(
    val triggers: List<AutomationTrigger>,
    val action: AutomationAction = AutomationAction.PROMPT,
    val position: AutomationPosition = AutomationPosition.AFTER_REPLY,
    val returnResult: Boolean = false,
    @Serializable(with = com.mine.minechat.core.model.StoredAutomationRecipe::class)
    val recipe: com.mine.minechat.core.model.AutomationRecipe? = null,
    val version: Int = 1,
) {
    fun encode(json: Json): String = json.encodeToString(serializer(), this)

    companion object {
        private val legacyTriggers = ListSerializer(AutomationTrigger.serializer())

        fun decode(json: Json, id: String, value: String): TaskSettings {
            if (value.trimStart().startsWith('{')) return json.decodeFromString(serializer(), value)
            val action = when (id) {
                MEMORY_CONSOLIDATION_TASK_ID -> AutomationAction.MEMORY_CONSOLIDATE
                BEFORE_RUN_KNOWLEDGE_TASK_ID -> AutomationAction.KNOWLEDGE_RETRIEVE
                AFTER_RUN_IMAGE_TASK_ID -> AutomationAction.REPLY_IMAGE
                else -> AutomationAction.PROMPT
            }
            val triggers = runCatching { json.decodeFromString(legacyTriggers, value) }.getOrDefault(emptyList())
            return TaskSettings(triggers, action)
        }
    }
}
