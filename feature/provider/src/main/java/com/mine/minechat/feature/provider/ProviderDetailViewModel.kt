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

/** 连接测试的超时（最小请求；超过即按失败回执，不无限等）。 */
private const val ConnectionTestTimeoutMs = 15_000L
/** 连接测试允许的最大输出 token（最小请求：不让模型长篇大论，只验通不通）。 */
private const val ConnectionTestMaxTokens = 16

/** 提供商详情 VM：load 回填该提供商 + 归属模型；保存写回连接配置，模型增删写回仓库（手动新增/编辑走 ModelEditViewModel）；启用切换自列表页收编至此（删除留在列表页三点弹层）。
 *  格式（ProviderType）只读：创建即定型，本页无切换入口（见 `Provider` KDoc）。
 * 底部动作圆接管保存/测试/获取/添加；连接测试 = 用**未保存草稿**配置 + 该提供商第一个 CHAT 模型发一条最小请求。 */
class ProviderDetailViewModel(
    private val providerRepo: ProviderRepository,
    private val modelRepo: ModelRepository,
    private val remoteModelRepo: RemoteModelRepository,
    private val chatStreamRepo: ChatStreamRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProviderDetailUiState())
    val uiState: StateFlow<ProviderDetailUiState> = _uiState.asStateFlow()

    /** 一次性回执（保存 / 连接测试）；Screen 收进 Snackbar。 */
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    /** 归属模型热订阅：模型编辑子页保存/删除后本页列表立即跟上（不必重进详情）。 */
    private var modelsJob: Job? = null

    private fun notify(text: String) {
        _events.tryEmit(text)
    }

    fun load(providerId: String) {
        modelsJob?.cancel()
        viewModelScope.launch {
            val provider = providerRepo.getById(providerId) ?: return@launch
            // 先挂热订阅再落初始值：fake/首帧的空表发射不会覆盖刚读出的归属列表。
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
                // 单份连接配置（格式定型后不再分桶）
                baseUrl = provider.baseUrl,
                apiKey = provider.apiKey,
                path = provider.path,
                enabled = provider.enabled,
                // 归属模型：按提供商主键直取（身份链 id→id，不再按名换算）
                models = modelRepo.getByProvider(provider.id),
            )
        }
    }

    /**
     * 「自动获取模型」：按当前表单地址/密钥拉取远端模型目录（进入模型页时自动调用一次，用最新已保存配置；失败静默）。
     * [force] = true 跳过仓储层的模型目录缓存（进入模型页时必须真的打网络；打开获取挑选器不再调用）。
     */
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
                // 获取失败静默：不展示报错，列表留空（重进模型页会自动重拉）
                _uiState.update { it.copy(availableModelsLoading = false) }
            }
    }

    /** 进入模型页时唯一自动获取入口；已有请求在飞时直接复用，不并发打第二次。 */
    fun onRefreshModels() {
        if (_uiState.value.availableModelsLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(availableModelsLoading = true) }
            fetchAvailableModels(force = true)
        }
    }

    /**
     * 连接测试：用**未保存草稿**的地址/密钥/路径 + 该提供商**第一个 CHAT 模型**
     * 发一条最小请求（`ping`，maxTokens=16），收到首个正文/完成即成功，按耗时回执。
     * 目的 = 配完当场发现不通，别等进会话才炸；不落库、不改任何配置。
     */
    fun onTestConnection() {
        val s = _uiState.value
        if (s.testing) return
        val model = s.models.firstOrNull { it.type == ModelType.CHAT }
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

    // 四个单行文本框：粘贴多行/带尾换行的文本时去掉 \n \r，保持字段真正的单行（否则换行进 apiKey 会让 OkHttp 报头注入错）
    fun onNameChange(value: String) = _uiState.update { it.copy(name = value.singleLine()) }
    fun onBaseUrlChange(value: String) = _uiState.update {
        it.copy(baseUrl = value.singleLine(), baseUrlError = false)
    }
    fun onApiKeyChange(value: String) = _uiState.update { it.copy(apiKey = value.singleLine()) }
    fun onPathChange(value: String) = _uiState.update {
        it.copy(path = value.singleLine(), pathError = false)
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
            // id 空 = 新挂载（远端目录/表单）：仓库按 (providerId, wireId) 查重，已有则复用主键，否则铸 UUID。
            // 仓库的种类守卫可能拒绝（如把语音模型挂到 MODEL 提供商）——收成 Snackbar，不让页面崩。
            val added = runCatching { modelRepo.upsert(model.copy(providerId = providerId)) }
                .onFailure { notify("添加失败：${it.message ?: "模型类型与提供商不匹配"}") }
                .isSuccess
            if (added) {
                _uiState.update { it.copy(models = modelRepo.getByProvider(providerId)) }
            }
        }
    }

    /** 保存连接配置；providerId 空（未 load）或地址/路径为空（校验未过）则视为失败。
     * 校验通过即回写 savedName 快照。 */
    fun onSave(): Boolean {
        val s = _uiState.value
        if (s.providerId.isBlank()) {
            notify("保存失败：提供商未加载")
            return false
        }
        // 保存校验：地址与路径不得为空（编辑态允许删空，保存时拦下并标红，不落库）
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
                ),
            )
        }
        notify("已保存")
        return true
    }
}

/** 单行输入去换行：粘贴带 \n / \r 的文本时只拿掉换行符，保留空格（对齐「单行」语义）。 */
private fun String.singleLine(): String = filterNot { it == '\n' || it == '\r' }