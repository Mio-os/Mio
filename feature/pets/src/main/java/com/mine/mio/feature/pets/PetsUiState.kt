package com.mine.mio.feature.pets

import com.mine.mio.core.audio.VoiceInputState
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.PetSettings
import com.mine.mio.core.pets.pack.PetPackEntry

internal data class PetsCatalog(
    val settings: PetSettings = PetSettings(),
    val assistants: List<Assistant> = emptyList(),
    val sessions: List<ChatSession> = emptyList(),
    val loaded: Boolean = false,
    val models: List<PetPackEntry> = emptyList(),
) {
    val assistant get() = assistants.firstOrNull { it.id == settings.binding?.assistantId }
    val session get() = sessions.firstOrNull {
        it.id == settings.binding?.sessionId && it.assistantId == assistant?.id
    }
    val binding: PetBinding?
        get() = settings.binding?.takeIf { assistant != null && (it.sessionId == null || session != null) }
}

internal data class PetSubmission(val binding: PetBinding, val runId: String, val queued: Boolean)

internal data class PetVoiceDraft(val binding: PetBinding, val text: String)

internal data class PetOutcomeNotice(
    val runId: String,
    val success: Boolean,
    val summary: String?,
)

internal data class PetsControls(
    val drafts: Map<PetBinding, String> = emptyMap(),
    val sending: Boolean = false,
    val error: String? = null,
    val submitted: PetSubmission? = null,
    val unread: PetBinding? = null,
)

internal data class PetsUiState(
    val catalog: PetsCatalog = PetsCatalog(),
    val tasks: PetTasksSnapshot = PetTasksSnapshot(),
    val controls: PetsControls = PetsControls(),
    val voice: VoiceInputState = VoiceInputState(),
    val taskSessionId: String? = null,
) {
    val taskSession get() = catalog.sessions.firstOrNull { it.id == taskSessionId && it.assistantId == catalog.binding?.assistantId }
    val draft: String get() = controls.drafts[catalog.binding].orEmpty()
    val busy: Boolean get() = controls.sending
    val submitted get() = controls.submitted?.takeIf { it.binding == catalog.binding }
    val hasUnreadResult get() = catalog.binding?.let { it == controls.unread } == true
}
