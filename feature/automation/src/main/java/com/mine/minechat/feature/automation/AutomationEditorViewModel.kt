package com.mine.minechat.feature.automation

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.automation.AutomationDraftError
import com.mine.minechat.core.domain.automation.createFromDraft
import com.mine.minechat.core.domain.automation.draftError
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationCreateResult
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTarget
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.chatSelectable
import kotlin.reflect.KProperty1
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationEditorViewModel(
    private val repo: AutomationRepository,
    assistantRepo: AssistantRepository,
    modelRepo: ModelRepository,
    presetRepo: PresetRepository,
    private val sessions: SessionRepository,
) : ViewModel() {
    private val selectedScope = MutableStateFlow("" to "")
    private var scopeBase by mutableStateOf<Pair<Pair<String, String>, AgentConfigBaseline?>?>(null)
    private var draftInitialized = false
    private var sessionAssistantId: String? = null

    internal var draft by mutableStateOf(AutomationTask("", "", anchorType = "", anchorId = "", enabled = false, recipe = com.mine.minechat.core.model.AutomationRecipe()))
    internal var draftName by mutableStateOf("")
    internal var draftExecutionSelected by mutableStateOf(false)
    internal var draftTriggers by mutableStateOf(formStateOf(emptyList()))
    internal var saving by mutableStateOf(false)
        private set

    internal val bindingConfig by derivedStateOf {
        scopeBase?.takeIf { it.first == (draft.anchorType to draft.anchorId) }?.let { (_, base) ->
            AgentConfigResolver.automation(base ?: AgentConfigResolver.builtin, draft.id, draft.bindingOverrides)
        }
    }

    val models = modelRepo.models.map { it.chatSelectable() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), modelRepo.modelsSnapshot().chatSelectable())
    val presets = presetRepo.presets.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val assistants = assistantRepo.assistants
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), assistantRepo.assistantsSnapshot())

    init {
        viewModelScope.launch {
            selectedScope
                .flatMapLatest { scope -> repo.observeConfigBase(scope.first, scope.second).map { scope to it } }
                .collect { scopeBase = it }
        }
    }

    internal fun initializeDraft(anchorSessionId: String?) {
        if (draftInitialized) return
        draftInitialized = true
        if (anchorSessionId != null) setDraftScope("SESSION", anchorSessionId)
    }

    internal fun observeSession(id: String) = sessions.observeById(id)

    internal fun setScope(target: AutomationTarget): AutomationScopeResult {
        sessionAssistantId = (target as? AutomationTarget.Session)?.assistantId
        setDraftScope(target.anchorType, target.anchorId)
        return AutomationScopeResult.APPLIED
    }

    private fun setDraftScope(type: String, id: String) {
        draft = draft.copy(anchorType = type, anchorId = id)
        selectedScope.value = type to id
    }

    internal fun writeBinding(field: KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)? = null) {
        val values = transform?.invoke(AgentConfigResolver.explicitAutomationValues(draft.bindingOverrides))
        draft = draft.copy(bindingOverrides = AgentConfigResolver.patchField(draft.bindingOverrides, field.name, values))
    }

    internal fun toggleDraftTool(group: String, enabled: Boolean) {
        val active = bindingConfig?.values?.localTools ?: return
        val groups = if (enabled) (active + group).distinct() else active - group
        writeBinding(SessionConfig::localTools) { it.copy(localTools = groups) }
    }

    internal fun saveDraft(onError: (Int?) -> Unit, onSaved: () -> Unit) {
        if (saving) return
        val built = buildTriggers(draftTriggers)
        val task = draft.copy(title = draftName.trim(), triggers = built.triggers)
        val invalid = task.draftError()
        val error = when {
            invalid == AutomationDraftError.TITLE_REQUIRED -> R.string.automation_field_required
            !draftExecutionSelected && task.enabled -> R.string.automation_error_no_execution
            built.invalid -> R.string.automation_field_invalid
            invalid == AutomationDraftError.TRIGGER_REQUIRED -> R.string.automation_error_no_trigger
            invalid == AutomationDraftError.EXECUTION_INCOMPATIBLE -> R.string.automation_execution_incompatible
            invalid == AutomationDraftError.SCOPE_REQUIRED -> R.string.automation_error_anchor
            else -> null
        }
        onError(error)
        if (error != null) return

        val expectedAssistant = sessionAssistantId
        saving = true
        viewModelScope.launch {
            try {
                when (repo.createFromDraft(task, expectedAssistant)) {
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
