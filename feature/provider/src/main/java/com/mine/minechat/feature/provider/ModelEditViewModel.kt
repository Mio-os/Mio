package com.mine.minechat.feature.provider

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 模型新增/编辑页 VM：草稿态 + 显式保存。
 *
 * - 新增：空草稿（providerId 已戳定）→ 保存走 [ModelRepository.upsert]（id 空 = 仓库查重/铸 UUID）；
 * - 编辑：按 id 读库回填；模型已被删 ⇒ [ModelEditUiState.missing]，页面回退（不落成新建）；
 * - **类型始终可改**：自动获取的类型只是 wire 名启发式，用户可在此纠正；改类型不自动修引用，也不拦保存。
 */
class ModelEditViewModel(
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ModelEditUiState())
    val uiState: StateFlow<ModelEditUiState> = _uiState.asStateFlow()

    /** 一次性回执（保存成功/失败、校验），Screen 收进 Snackbar。 */
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    /** 编辑态的原值（脏判定基线）；新增态为 null。 */
    private var original: ModelInfo? = null

    /** 新增页里「显示名称是否已被人工改过」：改过就与模型 ID 脱钩，之后 ID 再变不再覆盖它。 */
    private var displayNameEdited = false

    fun load(providerId: String, modelId: String?) {
        viewModelScope.launch {
            displayNameEdited = false
            val provider = providerRepo.getById(providerId)
            val providerType = provider?.type
            val providerKind = provider?.kind ?: ProviderKind.MODEL
            if (modelId.isNullOrBlank()) {
                original = null
                _uiState.value = ModelEditUiState(
                    providerId = providerId,
                    draft = emptyDraft(providerId),
                    providerType = providerType,
                    providerKind = providerKind,
                    isEdit = false,
                    loaded = true,
                )
                return@launch
            }
            val model = modelRepo.getById(modelId)
            if (model == null) {
                original = null
                _uiState.value = ModelEditUiState(
                    providerId = providerId,
                    modelId = modelId,
                    providerType = providerType,
                    providerKind = providerKind,
                    isEdit = true,
                    loaded = true,
                    missing = true,
                )
                return@launch
            }
            original = model
            _uiState.value = ModelEditUiState(
                providerId = providerId,
                modelId = modelId,
                draft = model,
                providerType = providerType,
                providerKind = providerKind,
                isEdit = true,
                loaded = true,
            )
        }
    }

    /**
     * 模型 ID 输入（仅新增态可写）：显示名称**未被人工改过**时实时镜像同一串文字。
     * 编辑态 ID 只读，这里直接忽略，结构上锁死。
     */
    fun onWireIdChange(value: String) {
        _uiState.update { state ->
            if (!state.loaded || state.missing || state.isEdit) state
            else state.copy(
                draft = state.draft.copy(
                    wireId = value,
                    name = if (displayNameEdited) state.draft.name else value,
                ),
            )
        }
    }

    /** 显示名称输入：一旦人工改过就与模型 ID 脱钩（之后 ID 再变也不覆盖它）。 */
    fun onNameChange(value: String) {
        displayNameEdited = true
        _uiState.update { state ->
            if (!state.loaded || state.missing) state
            else state.copy(draft = state.draft.copy(name = value))
        }
    }

    /**
     * 思考字段整体编辑：与所属协议默认相等 ⇒ 存 null（跟随默认，不把默认烧进库）；
     * 否则整包替换。非 CHAT 模型不改（页面也不露出编辑器）。
     */
    fun onThinkingChange(next: ThinkingConfig) {
        _uiState.update { state ->
            if (!state.loaded || state.missing || state.draft.type != ModelType.CHAT) {
                state
            } else {
                val normalized = if (state.providerType?.let { next == it.defaultThinking() } == true) null else next
                state.copy(draft = state.draft.copy(thinking = normalized))
            }
        }
    }

    /** 其余字段的草稿改口：都经 `copy` 改在最新草稿上，避免闭包捕获旧值。 */
    fun onDraftChange(transform: (ModelInfo) -> ModelInfo) {
        _uiState.update { state ->
            if (!state.loaded || state.missing) state
            else {
                val next = transform(state.draft)
                // 编辑态模型 ID 是身份，任何路径都不许改（UI 已 readOnly，这里再兜一道）。
                state.copy(draft = if (state.isEdit) next.copy(wireId = state.draft.wireId) else next)
            }
        }
    }

    /** 脏判定：编辑看与库中原值的差；新增看是否还是空草稿。 */
    fun isDirty(): Boolean {
        val state = _uiState.value
        if (!state.loaded || state.missing) return false
        return if (state.isEdit) original != state.draft else state.draft != emptyDraft(state.providerId)
    }

    /** 显式保存：校验 → upsert → 回执 + [onSaved]（宿主 pop）。 */
    fun save(onSaved: () -> Unit) {
        val state = _uiState.value
        if (!state.loaded || state.missing || state.saving) return
        if (!state.canSave) {
            _events.tryEmit("模型 ID 与显示名称不能为空")
            return
        }
        // 种类守卫：提供商只能挂它允许的模型类型（UI 的候选集已按 kind 收窄，这里兜底）
        if (!state.providerKind.allows(state.draft.type)) {
            _events.tryEmit("该提供商不接受此模型类型")
            return
        }
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            runCatching { modelRepo.upsert(state.draft.copy(providerId = state.providerId)) }
                .onSuccess {
                    _events.tryEmit(if (state.isEdit) "已保存" else "已添加")
                    onSaved()
                }
                .onFailure { error ->
                    _uiState.update { it.copy(saving = false) }
                    _events.tryEmit("保存失败：${error.message ?: "未知错误"}")
                }
        }
    }

    private fun emptyDraft(providerId: String) =
        ModelInfo(id = "", wireId = "", name = "", providerId = providerId)
}
