package com.mine.mio.feature.provider

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.validateHttpUrl
import com.mine.mio.core.model.validateStrictDialectPatchJson
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RemoteModelRepository
import com.mine.mio.core.domain.task.ProviderConnectionResult
import com.mine.mio.core.domain.task.testConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 提供商详情 VM：load 回填连接配置 + 归属模型；保存/测试/获取/添加由底部动作圆驱动。
// 格式只读（创建即定型）；连接测试用未保存草稿 + 第一个 CHAT 模型发最小请求。
class ProviderDetailViewModel(
    private val providerRepo: ProviderRepository,
    private val modelRepo: ModelRepository,
    private val remoteModelRepo: RemoteModelRepository,
    private val chatStreamRepo: ChatStreamRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProviderDetailUiState())
    val uiState: StateFlow<ProviderDetailUiState> = _uiState.asStateFlow()

    private var seeded = false

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场以库真值接管；models 热订阅由 load 挂（seed 只种连接配置表单）。
    fun seed(provider: Provider) {
        if (seeded || _uiState.value.providerId.isNotBlank()) return
        seeded = true
        _uiState.value = ProviderDetailUiState(
            providerId = provider.id,
            name = provider.name,
            savedName = provider.name,
            type = provider.type,
            baseUrl = provider.baseUrl,
            apiKey = provider.apiKey,
            path = provider.path,
            enabled = provider.enabled,
            thinkingPassback = provider.thinkingPassback,
            protocolConfig = provider.protocolConfig,
        )
    }

    // 一次性回执（保存 / 连接测试），Screen 收进 Snackbar。
    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    // 加载与归属模型热订阅：编辑子页改动后本页列表立即跟上。
    private var loadJob: Job? = null
    private var modelsJob: Job? = null

    private fun notify(text: String, type: AppSnackbarType) {
        _events.tryEmit(AppSnackbarNotice(text, type))
    }

    fun load(providerId: String) {
        loadJob?.cancel()
        modelsJob?.cancel()
        loadJob = viewModelScope.launch {
            val provider = try {
                providerRepo.getById(providerId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "加载提供商失败: providerId=$providerId", e)
                val detail = e.message?.trim().orEmpty()
                notify(if (detail.isNotEmpty()) "加载失败：$detail" else "加载提供商失败，请重试", AppSnackbarType.Error)
                null
            } ?: return@launch
            // 先挂热订阅再落初始值，避免空表发射覆盖归属列表。
            modelsJob = viewModelScope.launch {
                modelRepo.models
                    .catch { e -> MineLog.w(TAG, "观察提供商模型流失败: providerId=$providerId", e) }
                    .collect { all ->
                        _uiState.update { state ->
                            state.copy(models = all.filter { it.providerId == providerId })
                        }
                    }
            }
            val loadedModels = try {
                modelRepo.getByProvider(provider.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "读取归属模型失败: providerId=${provider.id}", e)
                emptyList()
            }
            _uiState.update { prev ->
                val sameProvider = prev.providerId == provider.id
                ProviderDetailUiState(
                    providerId = provider.id,
                    name = provider.name,
                    savedName = provider.name,
                    type = provider.type,
                    // 单份连接配置
                    baseUrl = provider.baseUrl,
                    apiKey = provider.apiKey,
                    path = provider.path,
                    enabled = provider.enabled,
                    thinkingPassback = provider.thinkingPassback,
                    protocolConfig = provider.protocolConfig,
                    // 归属模型按提供商主键直取
                    models = loadedModels,
                    // 同提供商（如 seed 后 load 接管）保留在途或已捕获的远端模型拉取态；切提供商则清空。
                    availableModels = if (sameProvider) prev.availableModels else emptyList(),
                    availableModelsLoading = if (sameProvider) prev.availableModelsLoading else false,
                    availableModelsError = if (sameProvider) prev.availableModelsError else null,
                )
            }
        }
    }

    // 拉取远端模型目录；force = true 跳过仓储层缓存，失败保留可读错误状态并弹 Snackbar。
    private suspend fun fetchAvailableModels(force: Boolean = false) {
        val s = _uiState.value
        val requestProviderId = s.providerId
        val provider = Provider(
            id = s.providerId, name = s.name, type = s.type,
            baseUrl = s.baseUrl, apiKey = s.apiKey, path = s.path,
            protocolConfig = s.protocolConfig,
        )
        try {
            val models = remoteModelRepo.listModels(provider, forceRefresh = force)
            _uiState.update { state ->
                if (state.providerId != requestProviderId) state
                else state.copy(
                    availableModels = models,
                    availableModelsLoading = false,
                    availableModelsError = null,
                )
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            MineLog.w(TAG, "拉取远端模型失败: providerId=$requestProviderId", failure)
            val message = formatFetchModelsError(failure)
            var isCurrentProvider = false
            _uiState.update { state ->
                val matches = state.providerId == requestProviderId
                isCurrentProvider = matches
                if (!matches) {
                    state
                } else {
                    state.copy(
                        availableModels = emptyList(),
                        availableModelsLoading = false,
                        availableModelsError = message,
                    )
                }
            }
            if (isCurrentProvider) {
                notify(message, AppSnackbarType.Error)
            }
        }
    }

    // 进入模型页或点击重试时的获取入口；请求在飞时不并发重打。
    fun onRefreshModels() {
        if (_uiState.value.availableModelsLoading) return
        _uiState.update {
            it.copy(availableModelsLoading = true, availableModelsError = null)
        }
        viewModelScope.launch {
            fetchAvailableModels(force = true)
        }
    }

    // 连接测试：用未保存草稿 + 指定 CHAT 模型（null = 该提供商第一个 CHAT 模型）发最小请求，按耗时回执；不落库。
    // modelId = 库主键（挑选器传下来的）；非 CHAT 或已删 ⇒ 回落第一个 CHAT，绝不因此不打网络。
    fun onTestConnection(modelId: String? = null) {
        val s = _uiState.value
        if (s.testing) return
        val provider = Provider(
            id = s.providerId, name = s.name, type = s.type,
            baseUrl = s.baseUrl, apiKey = s.apiKey, path = s.path, enabled = s.enabled,
            protocolConfig = s.protocolConfig,
        )
        _uiState.update { it.copy(testing = true) }
        viewModelScope.launch {
            try {
                val result = chatStreamRepo.testConnection(provider, s.models, modelId)
                when (result) {
                    ProviderConnectionResult.MissingModel ->
                        notify("请先在模型页添加一个聊天模型", AppSnackbarType.Error)
                    ProviderConnectionResult.MissingAddress ->
                        notify("API 地址与路径不能为空", AppSnackbarType.Error)
                    is ProviderConnectionResult.Timeout ->
                        notify("连接超时（${result.timeoutMs / 1_000} 秒）：${result.model}", AppSnackbarType.Error)
                    is ProviderConnectionResult.Connected ->
                        notify("连接成功：${result.model} · ${result.elapsedMs}ms", AppSnackbarType.Success)
                    is ProviderConnectionResult.Failed ->
                        notify("连接失败：${result.reason ?: "未知错误"}", AppSnackbarType.Error)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "连接测试异常: providerId=${s.providerId}", e)
                notify("连接失败：${e.message?.takeIf { it.isNotBlank() } ?: "未知错误"}", AppSnackbarType.Error)
            } finally {
                _uiState.update { it.copy(testing = false) }
            }
        }
    }

    // 单行文本框输入：粘贴时去掉换行符，保持字段单行，编辑即清对应错误提示。
    fun onNameChange(value: String) = _uiState.update {
        it.copy(name = value.singleLine(), nameErrorMessage = null)
    }
    fun onBaseUrlChange(value: String) = _uiState.update {
        it.copy(baseUrl = value.singleLine(), baseUrlErrorMessage = null)
    }
    fun onApiKeyChange(value: String) = _uiState.update { it.copy(apiKey = value.singleLine()) }
    fun onPathChange(value: String) = _uiState.update {
        it.copy(path = value.singleLine(), pathError = false)
    }
    fun onProtocolConfigChange(value: String) = _uiState.update {
        it.copy(protocolConfig = value)
    }

    // 启用切换：即时落库，只改 enabled，不写表单草稿；失败自动回滚并提示。
    fun onToggleEnabled() {
        val s = _uiState.value
        if (s.providerId.isBlank()) return
        val previous = s.enabled
        val next = !previous
        _uiState.update { it.copy(enabled = next) }
        viewModelScope.launch {
            try {
                val stored = providerRepo.getById(s.providerId) ?: return@launch
                providerRepo.upsert(stored.copy(enabled = next))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切换提供商启用状态失败: providerId=${s.providerId}", e)
                _uiState.update { cur ->
                    if (cur.providerId == s.providerId && cur.enabled == next) cur.copy(enabled = previous) else cur
                }
                notify("更新启用状态失败：${e.message?.takeIf { it.isNotBlank() } ?: "请重试"}", AppSnackbarType.Error)
            }
        }
    }

    // 思考回传切换：即时落库，只改 thinkingPassback，不写表单草稿；失败自动回滚并提示。
    fun onToggleThinkingPassback() {
        val s = _uiState.value
        if (s.providerId.isBlank()) return
        val previous = s.thinkingPassback
        val next = !previous
        _uiState.update { it.copy(thinkingPassback = next) }
        viewModelScope.launch {
            try {
                val stored = providerRepo.getById(s.providerId) ?: return@launch
                providerRepo.upsert(stored.copy(thinkingPassback = next))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切换思考回传开关失败: providerId=${s.providerId}", e)
                _uiState.update { cur ->
                    if (cur.providerId == s.providerId && cur.thinkingPassback == next) {
                        cur.copy(thinkingPassback = previous)
                    } else {
                        cur
                    }
                }
                notify("更新思考回传设置失败：${e.message?.takeIf { it.isNotBlank() } ?: "请重试"}", AppSnackbarType.Error)
            }
        }
    }

    fun onDeleteModel(id: String) {
        viewModelScope.launch {
            val providerId = _uiState.value.providerId
            try {
                modelRepo.delete(id)
                val updated = modelRepo.getByProvider(providerId)
                _uiState.update { if (it.providerId == providerId) it.copy(models = updated) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "删除模型失败: providerId=$providerId, modelId=$id", e)
                notify("删除失败：${e.message?.takeIf { it.isNotBlank() } ?: "请重试"}", AppSnackbarType.Error)
            }
        }
    }

    fun onAddModel(model: ModelInfo) {
        viewModelScope.launch {
            val providerId = _uiState.value.providerId
            // id 空 = 新挂载：仓库按 (providerId, wireId) 查重复用主键；种类守卫拒绝时收成 Snackbar。
            val added = try {
                modelRepo.upsert(model.copy(providerId = providerId))
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "添加模型失败: providerId=$providerId, wireId=${model.wireId}", e)
                notify("添加失败：${e.message ?: "模型类型与提供商不匹配"}", AppSnackbarType.Error)
                false
            }
            if (added) {
                try {
                    val updated = modelRepo.getByProvider(providerId)
                    _uiState.update { if (it.providerId == providerId) it.copy(models = updated) else it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "添加后重拉模型列表失败: providerId=$providerId", e)
                }
            }
        }
    }

    // 保存连接配置：防重入 + 前置校验名称、URL 格式与路径；通过后 trim 写库并回写 savedName。
    fun onSave(): Boolean {
        val s = _uiState.value
        if (s.saving) return false
        if (s.providerId.isBlank()) {
            notify("保存失败：提供商未加载", AppSnackbarType.Error)
            return false
        }
        val trimmedName = s.name.trim()
        val trimmedBaseUrl = s.baseUrl.trim()
        val nameError = if (trimmedName.isEmpty()) "请填写提供商名称" else null
        val baseUrlError = when {
            trimmedBaseUrl.isEmpty() -> "API 地址不能为空"
            else -> validateHttpUrl(trimmedBaseUrl, "Base URL")
        }
        val pathEmpty = s.path.isBlank()
        if (nameError != null || baseUrlError != null || pathEmpty) {
            _uiState.update {
                it.copy(
                    nameErrorMessage = nameError,
                    baseUrlErrorMessage = baseUrlError,
                    pathError = pathEmpty,
                )
            }
            val notice = when {
                nameError != null -> nameError
                baseUrlError != null && pathEmpty && trimmedBaseUrl.isEmpty() -> "API 地址与路径不能为空"
                baseUrlError != null -> baseUrlError
                else -> "路径不能为空"
            }
            notify(notice, AppSnackbarType.Error)
            return false
        }
        val dialectResult = validateStrictDialectPatchJson(s.protocolConfig)
        if (dialectResult.isFailure) {
            val errMsg = dialectResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                ?: "协议方言配置格式无效"
            notify(errMsg, AppSnackbarType.Error)
            return false
        }
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                providerRepo.upsert(
                    Provider(
                        id = s.providerId,
                        name = trimmedName,
                        type = s.type,
                        baseUrl = trimmedBaseUrl,
                        apiKey = s.apiKey,
                        path = s.path,
                        enabled = s.enabled,
                        thinkingPassback = s.thinkingPassback,
                        protocolConfig = s.protocolConfig,
                    ),
                )
                _uiState.update { state ->
                    if (state.providerId != s.providerId) {
                        state
                    } else {
                        state.copy(
                            name = if (state.name == s.name) trimmedName else state.name,
                            savedName = trimmedName,
                            baseUrl = if (state.baseUrl == s.baseUrl) trimmedBaseUrl else state.baseUrl,
                            nameErrorMessage = null,
                            baseUrlErrorMessage = null,
                            pathError = false,
                        )
                    }
                }
                notify("已保存", AppSnackbarType.Success)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                MineLog.w(TAG, "保存提供商失败: providerId=${s.providerId}", failure)
                val detail = failure.message?.trim().orEmpty()
                val notice = when {
                    detail.isEmpty() -> "保存失败，请重试"
                    detail.startsWith("保存失败") -> detail
                    else -> "保存失败：$detail"
                }
                if (detail.isNotEmpty()) {
                    val isUrlError = detail.contains("Base URL", ignoreCase = true) || detail.contains("API 地址")
                    val isNameError = detail.contains("名称")
                    if (isUrlError || isNameError) {
                        _uiState.update { state ->
                            if (state.providerId != s.providerId) {
                                state
                            } else {
                                state.copy(
                                    baseUrlErrorMessage = if (isUrlError) detail else state.baseUrlErrorMessage,
                                    nameErrorMessage = if (isNameError) detail else state.nameErrorMessage,
                                )
                            }
                        }
                    }
                }
                notify(notice, AppSnackbarType.Error)
            } finally {
                _uiState.update { it.copy(saving = false) }
            }
        }
        return true
    }

    private companion object {
        const val TAG = "ProviderDetailViewModel"
    }
}

// 格式化远端模型拉取异常：保留上游 HTTP 状态码与原因，不重复拼接「获取模型失败」。
private fun formatFetchModelsError(failure: Throwable): String {
    val detail = failure.message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    return when {
        detail.isEmpty() -> "获取模型失败，请检查网络连接或提供商配置后重试"
        detail.startsWith("获取模型失败") -> detail
        else -> "获取模型失败：$detail"
    }
}

// 单行输入去换行：只拿掉 \n / \r，保留空格。
private fun String.singleLine(): String = filterNot { it == '\n' || it == '\r' }
