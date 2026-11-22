package com.mine.minechat.feature.pets.settings

import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.feature.pets.PetsCatalog
import com.mine.minechat.feature.pets.model

internal data class PetSettingsDraft(
    val modelPath: String? = null,
    val assistantId: String? = null,
    val sessionId: String? = null,
) {
    fun selectAssistant(id: String) = if (id == assistantId) this else copy(assistantId = id, sessionId = null)
}

internal data class PetSettingsUiState(
    val catalog: PetsCatalog = PetsCatalog(),
    val draft: PetSettingsDraft? = null,
    val importing: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
) {
    val busy get() = importing || saving
    val model get() = catalog.models.firstOrNull { it.path == draft?.modelPath }
    val assistant get() = catalog.assistants.firstOrNull { it.id == draft?.assistantId }
    val sessions get() = catalog.sessions.filter { it.assistantId == assistant?.id }
    val session get() = sessions.firstOrNull { it.id == draft?.sessionId }
    val binding get() = assistant?.let { selected ->
        val id = draft?.sessionId
        if (id == null || session != null) PetBinding(selected.id, id) else null
    }
    val bindingCode get() = catalog.settings.bindingCode.takeIf {
        binding != null && binding == catalog.binding && model != null && model == catalog.model
    }
    val canSave get() = model != null && binding != null && bindingCode == null && !busy
}
