package com.mine.mio.feature.provider

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.ProviderKind
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.core.model.defaultThinking
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 模型新增/编辑页 VM：草稿态 + 显式保存；类型始终可改，编辑对象被删时置 missing 让页面回退。
class ModelEditViewModel(
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val media: MediaRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ModelEditUiState())
    val uiState: StateFlow<ModelEditUiState> = _uiState.asStateFlow()

    // 一次性回执，Screen 收进 Snackbar。
    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    // 编辑态原值（脏判定基线）；新增态为 null。
    private var original: ModelInfo? = null
    private var originalUseImageUrls = false

    // 显示名称是否已被人工改过（改过即与模型 ID 脱钩）。
    private var displayNameEdited = false

    // 首帧兜底：模型页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // providerType/Kind 由 load() 到场补真值（seed 期默认 MODEL，思考归一化在补齐前不比对默认）。
    fun seed(model: ModelInfo) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        original = model
        _uiState.value = ModelEditUiState(
            providerId = model.providerId,
            modelId = model.id,
            draft = model,
            isEdit = true,
            loaded = true,
        )
    }

    private var seeded = false

    fun load(providerId: String, modelId: String?) {
        viewModelScope.launch {
            displayNameEdited = false
            val provider = runCatching { providerRepo.getById(providerId) }.getOrNull()
            val providerType = provider?.type
            val providerKind = provider?.kind ?: ProviderKind.MODEL
            if (modelId.isNullOrBlank()) {
                original = null
                _uiState.value = ModelEditUiState(
                    providerId = providerId,
                    draft = emptyDraft(providerId),
                    providerType = providerType,
                    provider = provider,
                    providerKind = providerKind,
                    isEdit = false,
                    loaded = true,
                )
                return@launch
            }
            val model = runCatching { modelRepo.getById(modelId) }.getOrNull()
            if (model == null) {
                original = null
                _uiState.value = ModelEditUiState(
                    providerId = providerId,
                    modelId = modelId,
                    providerType = providerType,
                    provider = provider,
                    providerKind = providerKind,
                    isEdit = true,
                    loaded = true,
                    missing = true,
                )
                return@launch
            }
            original = model
            originalUseImageUrls = provider != null &&
                runCatching { media?.usesImageUrls(provider, model.id, model.wireId) == true }.getOrDefault(false)
            _uiState.value = ModelEditUiState(
                providerId = providerId,
                modelId = modelId,
                draft = model,
                providerType = providerType,
                provider = provider,
                providerKind = providerKind,
                isEdit = true,
                loaded = true,
                useImageUrls = originalUseImageUrls,
            )
        }
    }

    // 模型 ID 输入（仅新增态）：显示名未被人工改过时实时镜像；编辑态忽略。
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

    // 显示名称输入：人工改过即与模型 ID 脱钩。
    fun onNameChange(value: String) {
        displayNameEdited = true
        _uiState.update { state ->
            if (!state.loaded || state.missing) state
            else state.copy(draft = state.draft.copy(name = value))
        }
    }

    // 思考字段编辑：与协议默认相等存 null（跟随默认），否则整包替换；仅 CHAT 模型。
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

    fun onImageUrlsChange(enabled: Boolean) {
        _uiState.update { if (it.canUseImageUrls) it.copy(useImageUrls = enabled) else it }
    }

    // 其余字段的草稿改口：copy 到最新草稿上。
    fun onDraftChange(transform: (ModelInfo) -> ModelInfo) {
        _uiState.update { state ->
            if (!state.loaded || state.missing) state
            else {
                val next = transform(state.draft)
                // 编辑态模型 ID 只读，兜底不改
                state.copy(draft = if (state.isEdit) next.copy(wireId = state.draft.wireId) else next)
            }
        }
    }

    // 脏判定：编辑比原值，新增比空草稿。
    fun isDirty(): Boolean {
        val state = _uiState.value
        if (!state.loaded || state.missing) return false
        return if (state.isEdit) original != state.draft || state.useImageUrls != originalUseImageUrls
        else state.draft != emptyDraft(state.providerId)
    }

    // 显式保存：校验 → upsert → 回执 + onSaved（宿主 pop）。
    fun save(onSaved: () -> Unit) {
        val state = _uiState.value
        if (!state.loaded || state.missing || state.saving) return
        if (!state.canSave) {
            _events.tryEmit(AppSnackbarNotice("模型 ID 与显示名称不能为空", AppSnackbarType.Error))
            return
        }
        // 种类守卫兜底：提供商只接受允许的模型类型
        if (!state.providerKind.allows(state.draft.type)) {
            _events.tryEmit(AppSnackbarNotice("该提供商不接受此模型类型", AppSnackbarType.Error))
            return
        }
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            runCatching {
                modelRepo.upsert(state.draft.copy(providerId = state.providerId))
                val enabled = state.canUseImageUrls && state.useImageUrls
                val provider = state.provider
                if (provider != null && enabled != originalUseImageUrls) {
                    media?.setImageUrls(provider, state.draft.id, state.draft.wireId, enabled)
                }
            }
                .onSuccess {
                    _events.tryEmit(AppSnackbarNotice(if (state.isEdit) "已保存" else "已添加", AppSnackbarType.Success))
                    onSaved()
                }
                .onFailure { error ->
                    _uiState.update { it.copy(saving = false) }
                    _events.tryEmit(AppSnackbarNotice("保存失败：${error.message ?: "未知错误"}", AppSnackbarType.Error))
                }
        }
    }

    private fun emptyDraft(providerId: String) =
        ModelInfo(id = "", wireId = "", name = "", providerId = providerId)
}
