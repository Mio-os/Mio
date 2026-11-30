package com.mine.mio.core.repository

import com.mine.mio.core.model.AutomationAction
import com.mine.mio.core.model.AutomationPosition
import com.mine.mio.core.model.AutomationTrigger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class TaskSettings(
    val triggers: List<AutomationTrigger>,
    val action: AutomationAction = AutomationAction.PROMPT,
    val position: AutomationPosition = AutomationPosition.AFTER_REPLY,
    val returnResult: Boolean = false,
    @Serializable(with = com.mine.mio.core.model.StoredAutomationRecipe::class)
    val recipe: com.mine.mio.core.model.AutomationRecipe? = null,
    val version: Int = 1,
) {
    fun encode(json: Json): String = json.encodeToString(serializer(), this)

    companion object {
        fun decode(json: Json, id: String, value: String): TaskSettings =
            runCatching { json.decodeFromString(serializer(), value) }
                .getOrElse { TaskSettings(emptyList()) }
    }
}
