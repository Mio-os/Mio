package com.mine.minechat.feature.provider

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.RemoteModelRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 提供商详情 VM：load 回填该提供商 + 归属模型；保存写回连接配置，增删改模型写回仓库；启用切换自列表页收编至此（删除留在列表页三点弹层）。 */
class ProviderDetailViewModel(
    private val providerRepo: ProviderRepository,
    private val modelRepo: ModelRepository,
    private val remoteModelRepo: RemoteModelRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProviderDetailUiState())
    val uiState: StateFlow<ProviderDetailUiState> = _uiState.asStateFlow()

    fun load(providerId: String) {
        viewModelScope.launch {
            val provider = providerRepo.getById(providerId) ?: return@launch
            _uiState.value = ProviderDetailUiState(
                providerId = provider.id,
                name = provider.name,
                savedName = provider.name,
                type = provider.type,
                // 三份原值，空就空着（编辑不自动补默认；保存时校验非空）
                baseUrls = provider.baseUrls,
                apiKey = provider.apiKey,
                paths = provider.paths,
                enabled = provider.enabled,
                // 归属模型：按提供商主键直取（身份链 id→id，不再按名换算）
                models = modelRepo.getByProvider(provider.id),
            )
        }
    }

    /**
     * 「自动获取模型」：按当前表单地址/密钥拉取远端模型目录（进入模型页时自动调用，用最新已保存配置；失败静默）。
     * [force] = true 跳过仓储层的模型目录缓存（用户点「刷新」时必须真的打网络）。
     */
    private suspend fun fetchAvailableModels(force: Boolean = false) {
        val s = _uiState.value
        val provider = Provider(
            id = s.providerId, name = s.name, type = s.type,
            baseUrls = s.baseUrls, apiKey = s.apiKey, paths = s.paths,
        )
        runCatching { remoteModelRepo.listModels(provider, forceRefresh = force) }
            .onSuccess { models ->
                _uiState.update {
                    it.copy(availableModels = models, availableModelsLoading = false)
                }
            }
            .onFailure {
                // 获取失败静默：不展示报错，列表留空（重进模型页会自动重拉）
                _uiState.update { it.copy(availableModelsLoading = false) }
            }
    }

    fun onRefreshModels() {
        viewModelScope.launch {
            _uiState.update { it.copy(availableModelsLoading = true) }
            fetchAvailableModels(force = true)
        }
    }

    // 四个单行文本框：粘贴多行/带尾换行的文本时去掉 \n \r，保持字段真正的单行（否则换行进 apiKey 会让 OkHttp 报头注入错）
    fun onNameChange(value: String) = _uiState.update { it.copy(name = value.singleLine()) }
    fun onTypeChange(type: ProviderType) = _uiState.update {
        // 只切格式、不覆盖任何一份地址/路径；编辑态切到该格式的缓存值（错误标红一并清空）
        it.copy(type = type, baseUrlError = false, pathError = false)
    }
    fun onBaseUrlChange(value: String) = _uiState.update {
        it.copy(baseUrls = it.baseUrls + (it.type to value.singleLine()), baseUrlError = false)
    }
    fun onApiKeyChange(value: String) = _uiState.update { it.copy(apiKey = value.singleLine()) }
    fun onPathChange(value: String) = _uiState.update {
        it.copy(paths = it.paths + (it.type to value.singleLine()), pathError = false)
    }

    /** 启用 ⇄ 禁用：即时落库（取库内已存实体只改 enabled，不把未保存的表单草稿一并写进去）。 */
    fun onToggleEnabled() {
        val s = _uiState.value
        if (s.providerId.isBlank()) return
        val next = !s.enabled
        _uiState.update { it.copy(enabled = next) }
        viewModelScope.launch {
            val stored = providerRepo.getById(s.providerId) ?: return@launch
            providerRepo.upsert(stored.copy(enabled = next))
        }
    }

    fun onDeleteModel(id: String) {
        viewModelScope.launch {
            val providerId = _uiState.value.providerId
            modelRepo.delete(id)
            _uiState.update { it.copy(models = modelRepo.getByProvider(providerId)) }
        }
    }

    fun onAddModel(model: ModelInfo) {
        viewModelScope.launch {
            val providerId = _uiState.value.providerId
            // id 空 = 新挂载（远端目录/表单）：仓库按 (providerId, wireId) 查重，已有则复用主键，否则铸 UUID
            modelRepo.upsert(model.copy(providerId = providerId))
            _uiState.update { it.copy(models = modelRepo.getByProvider(providerId)) }
        }
    }

    fun onEditModel(model: ModelInfo) {
        viewModelScope.launch {
            val providerId = _uiState.value.providerId
            modelRepo.upsert(model.copy(providerId = providerId))
            _uiState.update { it.copy(models = modelRepo.getByProvider(providerId)) }
        }
    }

    /** 保存连接配置；providerId 空（未 load）或当前格式地址/路径为空（校验未过）则视为失败。
     *  校验通过即回写 savedName 快照（顶栏 logo/名称此刻才跟随更新，2026-09-18 用户拍板）。 */
    fun onSave(): Boolean {
        val s = _uiState.value
        if (s.providerId.isBlank()) return false
        // 保存校验：当前格式的地址与路径不得为空（编辑态允许删空，保存时拦下并标红，不落库）
        val baseUrlEmpty = s.baseUrl.isBlank()
        val pathEmpty = s.path.isBlank()
        if (baseUrlEmpty || pathEmpty) {
            _uiState.update { it.copy(baseUrlError = baseUrlEmpty, pathError = pathEmpty) }
            return false
        }
        _uiState.update { it.copy(savedName = s.name) }
        viewModelScope.launch {
            providerRepo.upsert(
                Provider(
                    id = s.providerId,
                    name = s.name,
                    type = s.type,
                    baseUrls = s.baseUrls,
                    apiKey = s.apiKey,
                    paths = s.paths,
                    enabled = s.enabled,
                ),
            )
        }
        return true
    }
}

/** 单行输入去换行：粘贴带 \n / \r 的文本时只拿掉换行符，保留空格（对齐「单行」语义）。 */
private fun String.singleLine(): String = filterNot { it == '\n' || it == '\r' }