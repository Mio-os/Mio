package com.mine.minechat.feature.automation

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationCreateResult
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTarget
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.chatSelectable
import com.mine.minechat.core.model.isSupportedSetup
import java.util.UUID
import kotlin.reflect.KProperty1
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AutomationEditorViewModel(
    private val repo: AutomationRepository,
    assistantRepo: AssistantRepository,
    modelRepo: ModelRepository,
    presetRepo: PresetRepository,
    private val sessions: SessionRepository,
) : ViewModel() {
    private val globalSource = AgentConfigSource(AgentConfigScope.GLOBAL)
    private var bases by mutableStateOf(emptyMap<AgentConfigSource, AgentConfigBaseline>())
    private var overrides by mutableStateOf(AgentConfigOverrides())
    private var draftInitialized = false
    private var sessionAssistantId: String? = null

    internal var draft by mutableStateOf(AutomationTask("", "", anchorType = "", anchorId = ""))
    internal var draftName by mutableStateOf("")
    internal var draftExecutionSelected by mutableStateOf(false)
    internal var draftTriggers by mutableStateOf(formStateOf(emptyList()))
    internal var saving by mutableStateOf(false)
        private set

    internal val bindingConfig by derivedStateOf {
        (bases[draft.configBase] ?: bases[globalSource])?.let { base ->
            AgentConfigResolver.automation(base, draft.id, overrides)
        }
    }

    val models = modelRepo.models.map { it.chatSelectable() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), modelRepo.modelsSnapshot().chatSelectable())
    val presets = presetRepo.presets.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val assistants = assistantRepo.assistants
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), assistantRepo.assistantsSnapshot())

    init {
        viewModelScope.launch { repo.observeConfigBases().collect { bases = it } }
    }

    internal fun initializeDraft(anchorSessionId: String?) {
        if (draftInitialized) return
        draftInitialized = true
        if (anchorSessionId != null) draft = draft.copy(anchorType = "SESSION", anchorId = anchorSessionId)
    }

    internal fun observeSession(id: String) = sessions.observeById(id)

    internal fun setScope(target: AutomationTarget): AutomationScopeResult {
        sessionAssistantId = (target as? AutomationTarget.Session)?.assistantId
        draft = draft.copy(anchorType = target.anchorType, anchorId = target.anchorId)
        return AutomationScopeResult.APPLIED
    }

    internal fun setConfigBase(assistantId: String) {
        val source = if (assistantId.isBlank()) globalSource else AgentConfigSource(AgentConfigScope.ASSISTANT, assistantId)
        draft = draft.copy(configBase = source)
    }

    internal fun writeBinding(field: KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)? = null) {
        val values = bindingConfig?.values ?: return
        overrides = AgentConfigResolver.patchField(overrides, field.name, transform?.invoke(values))
    }

    internal fun toggleDraftTool(group: String, enabled: Boolean) = writeBinding(SessionConfig::localTools) {
        it.copy(localTools = if (enabled) (it.localTools + group).distinct() else it.localTools - group)
    }

    internal fun saveDraft(onError: (Int?) -> Unit, onSaved: () -> Unit) {
        if (saving) return
        val built = buildTriggers(draftTriggers)
        val task = draft.copy(title = draftName.trim(), triggers = built.triggers)
        val error = when {
            task.title.isEmpty() -> R.string.automation_field_required
            !draftExecutionSelected -> R.string.automation_error_no_execution
            built.invalid -> R.string.automation_field_invalid
            task.triggers.isEmpty() -> R.string.automation_error_no_trigger
            !task.isSupportedSetup() -> R.string.automation_execution_incompatible
            task.anchorType != "GLOBAL" && task.anchorId.isBlank() -> R.string.automation_error_anchor
            else -> null
        }
        onError(error)
        if (error != null) return

        val bindings = overrides
        val expectedAssistant = sessionAssistantId
        saving = true
        viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val created = task.copy(id = "task-${UUID.randomUUID()}", createdAt = now, updatedAt = now)
                when (repo.createWithBindings(created, bindings, expectedAssistant)) {
                    AutomationCreateResult.CREATED -> onSaved()
                    AutomationCreateResult.PRESET_REQUIRED -> onError(R.string.automation_preset_required)
                    AutomationCreateResult.MISSING_SESSION -> onError(R.string.automation_scope_reselect_session)
                }
            } finally {
                saving = false
            }
        }
    }
}
