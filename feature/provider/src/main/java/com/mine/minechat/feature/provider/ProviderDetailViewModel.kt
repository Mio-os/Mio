package com.mine.minechat.feature.provider

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.RemoteModelRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

// 连接测试超时（毫秒）。
private const val ConnectionTestTimeoutMs = 15_000L
// 连接测试允许的最大输出 token（最小请求）。
private const val ConnectionTestMaxTokens = 16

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
        )
    }

    // 一次性回执（保存 / 连接测试），Screen 收进 Snackbar。
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    // 归属模型热订阅：编辑子页改动后本页列表立即跟上。
    private var modelsJob: Job? = null

    private fun notify(text: String) {
        _events.tryEmit(text)
    }

    fun load(providerId: String) {
        modelsJob?.cancel()
        viewModelScope.launch {
            val provider = providerRepo.getById(providerId) ?: return@launch
            // 先挂热订阅再落初始值，避免空表发射覆盖归属列表。
            modelsJob = viewModelScope.launch {
                modelRepo.models.collect { all ->
                    _uiState.update { state ->
                        state.copy(models = all.filter { it.providerId == providerId })
                    }
                }
            }
            _uiState.value = ProviderDetailUiState(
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
                // 归属模型按提供商主键直取
                models = modelRepo.getByProvider(provider.id),
            )
        }
    }

    // 拉取远端模型目录；force = true 跳过仓储层缓存，失败静默。
    private suspend fun fetchAvailableModels(force: Boolean = false) {
        val s = _uiState.value
        val provider = Provider(
            id = s.providerId, name = s.name, type = s.type,
            baseUrl = s.baseUrl, apiKey = s.apiKey, path = s.path,
        )
        runCatching { remoteModelRepo.listModels(provider, forceRefresh = force) }
            .onSuccess { models ->
                _uiState.update {
                    it.copy(availableModels = models, availableModelsLoading = false)
                }
            }
            .onFailure {
                // 获取失败静默，列表留空
                _uiState.update { it.copy(availableModelsLoading = false) }
            }
    }

    // 进入模型页时的自动获取入口；请求在飞时不并发重打。
    fun onRefreshModels() {
        if (_uiState.value.availableModelsLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(availableModelsLoading = true) }
            fetchAvailableModels(force = true)
        }
    }

    // 连接测试：用未保存草稿 + 指定 CHAT 模型（null = 该提供商第一个 CHAT 模型）发最小请求，按耗时回执；不落库。
    // modelId = 库主键（挑选器传下来的）；非 CHAT 或已删 ⇒ 回落第一个 CHAT，绝不因此不打网络。
    fun onTestConnection(modelId: String? = null) {
        val s = _uiState.value
        if (s.testing) return
        val model = pickTestModel(s.models, modelId)
        if (model == null) {
            notify("请先在模型页添加一个聊天模型")
            return
        }
        if (s.baseUrl.isBlank() || s.path.isBlank()) {
            notify("API 地址与路径不能为空")
            return
        }
        val provider = Provider(
            id = s.providerId, name = s.name, type = s.type,
            baseUrl = s.baseUrl, apiKey = s.apiKey, path = s.path, enabled = s.enabled,
        )
        _uiState.update { it.copy(testing = true) }
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            try {
                val event = withTimeout(ConnectionTestTimeoutMs) {
                    chatStreamRepo.stream(
                        ChatStreamRequest(
                            messages = listOf(PromptMessage("user", listOf("ping"))),
                            modelId = model.wireId,
                            provider = provider,
                            maxTokens = ConnectionTestMaxTokens,
                        ),
                    ).first {
                        it is ChatStreamEvent.TextDelta ||
                            it is ChatStreamEvent.Done ||
                            it is ChatStreamEvent.Failed
                    }
                }
                val elapsed = System.currentTimeMillis() - startedAt
                when (event) {
                    is ChatStreamEvent.Failed -> notify("连接失败：${event.message}")
                    else -> notify("连接成功：${model.displayName} · ${elapsed}ms")
                }
            } catch (e: TimeoutCancellationException) {
                notify("连接超时（15 秒）：${model.displayName}")
            } catch (e: NoSuchElementException) {
                notify("连接失败：无响应")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notify("连接失败：${e.message ?: "未知错误"}")
            } finally {
                _uiState.update { it.copy(testing = false) }
            }
        }
    }

    // 单行文本框输入：粘贴时去掉换行符，保持字段单行。
    fun onNameChange(value: String) = _uiState.update { it.copy(name = value.singleLine()) }
    fun onBaseUrlChange(value: String) = _uiState.update {
        it.copy(baseUrl = value.singleLine(), baseUrlError = false)
    }
    fun onApiKeyChange(value: String) = _uiState.update { it.copy(apiKey = value.singleLine()) }
    fun onPathChange(value: String) = _uiState.update {
        it.copy(path = value.singleLine(), pathError = false)
    }

    // 启用切换：即时落库，只改 enabled，不写表单草稿。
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

    // 思考回传切换：即时落库，只改 thinkingPassback，不写表单草稿。
    fun onToggleThinkingPassback() {
        val s = _uiState.value
        if (s.providerId.isBlank()) return
        val next = !s.thinkingPassback
        _uiState.update { it.copy(thinkingPassback = next) }
        viewModelScope.launch {
            val stored = providerRepo.getById(s.providerId) ?: return@launch
            providerRepo.upsert(stored.copy(thinkingPassback = next))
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
            // id 空 = 新挂载：仓库按 (providerId, wireId) 查重复用主键；种类守卫拒绝时收成 Snackbar。
            val added = runCatching { modelRepo.upsert(model.copy(providerId = providerId)) }
                .onFailure { notify("添加失败：${it.message ?: "模型类型与提供商不匹配"}") }
                .isSuccess
            if (added) {
                _uiState.update { it.copy(models = modelRepo.getByProvider(providerId)) }
            }
        }
    }

    // 保存连接配置：未 load 或地址/路径为空则失败；通过即回写 savedName。
    fun onSave(): Boolean {
        val s = _uiState.value
        if (s.providerId.isBlank()) {
            notify("保存失败：提供商未加载")
            return false
        }
        // 保存校验：地址与路径不得为空，空则标红不落库
        val baseUrlEmpty = s.baseUrl.isBlank()
        val pathEmpty = s.path.isBlank()
        if (baseUrlEmpty || pathEmpty) {
            _uiState.update { it.copy(baseUrlError = baseUrlEmpty, pathError = pathEmpty) }
            notify("API 地址与路径不能为空")
            return false
        }
        _uiState.update { it.copy(savedName = s.name) }
        viewModelScope.launch {
            providerRepo.upsert(
                Provider(
                    id = s.providerId,
                    name = s.name,
                    type = s.type,
                    baseUrl = s.baseUrl,
                    apiKey = s.apiKey,
                    path = s.path,
                    enabled = s.enabled,
                    thinkingPassback = s.thinkingPassback,
                ),
            )
        }
        notify("已保存")
        return true
    }
}

// 单行输入去换行：只拿掉 \n / \r，保留空格。
private fun String.singleLine(): String = filterNot { it == '\n' || it == '\r' }

// 连接测试的模型选择：指定 id 命中且为 CHAT ⇒ 用它；否则回落该提供商第一个 CHAT（旧行为，守旧消息/删模型）。
internal fun pickTestModel(models: List<ModelInfo>, modelId: String?): ModelInfo? {
    val picked = modelId?.let { id -> models.firstOrNull { it.id == id } }
    if (picked?.type == ModelType.CHAT) return picked
    return models.firstOrNull { it.type == ModelType.CHAT }
}