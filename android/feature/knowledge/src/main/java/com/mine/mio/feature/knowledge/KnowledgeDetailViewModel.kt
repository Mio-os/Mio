package com.mine.mio.feature.knowledge

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

// 配置改动落库防抖间隔
private const val SAVE_DEBOUNCE_MS = 300L

// 知识库详情页 ViewModel：加载库配置 + 文档流，配置改动即时防抖落库；文本抽取在 core:knowledge
class KnowledgeDetailViewModel(
    private val knowledgeBaseRepo: KnowledgeBaseRepository,
    private val indexRepo: KnowledgeIndexRepository,
    private val modelRepo: ModelRepository,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val boundNodeId: String? = serverNodes?.activeState?.value?.activeNodeId
    private fun isBoundNodeActive(): Boolean =
        boundNodeId == null || serverNodes?.activeState?.value?.activeNodeId == boundNodeId

    private val _uiState = MutableStateFlow(KnowledgeDetailUiState())
    val uiState: StateFlow<KnowledgeDetailUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    private val saveMutex = Mutex()
    private var loadJob: Job? = null
    private var docsJob: Job? = null
    private var saveJob: Job? = null
    private var hasPendingSave = false
    private var seeded = false

    private fun notifyError(error: Throwable, fallback: String) {
        val detail = error.message?.trim().orEmpty()
        _events.tryEmit(AppSnackbarNotice(detail.ifEmpty { fallback }, AppSnackbarType.Error))
    }

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // 模型清单与文档流由 load() 到场补真值。
    fun seed(kb: KnowledgeBase) {
        if (seeded || _uiState.value.kbId.isNotBlank()) return
        seeded = true
        _uiState.update {
            it.copy(
                kbId = kb.id,
                name = kb.name,
                embeddingModelId = kb.embeddingModelId,
                rerankModelId = kb.rerankModelId,
                topK = kb.topK,
                threshold = kb.threshold,
                dimensionsText = kb.dimensions?.toString() ?: "",
            )
        }
    }

    // 进入页面加载：库配置 + 模型清单 + 文档流订阅 + 陈旧块统计
    fun load(kbId: String) {
        if (!isBoundNodeActive()) return
        loadJob?.cancel()
        saveJob?.cancel()
        saveJob = null
        hasPendingSave = false
        loadJob = viewModelScope.launch {
            val kb = try {
                knowledgeBaseRepo.getById(kbId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "加载知识库配置失败: kbId=$kbId", e)
                if (isBoundNodeActive()) notifyError(e, "加载知识库失败，请重试")
                null
            } ?: return@launch
            if (!isBoundNodeActive()) return@launch
            val models = try {
                modelRepo.models.first()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "加载知识库可选模型失败: kbId=$kbId", e)
                emptyList()
            }
            if (!isBoundNodeActive()) return@launch
            _uiState.update {
                it.copy(
                    kbId = kb.id,
                    name = kb.name,
                    embeddingModelId = kb.embeddingModelId,
                    rerankModelId = kb.rerankModelId,
                    topK = kb.topK,
                    threshold = kb.threshold,
                    dimensionsText = kb.dimensions?.toString() ?: "",
                    allModels = models,
                )
            }
            refreshStaleCount()
        }
        docsJob?.cancel()
        docsJob = viewModelScope.launch {
            indexRepo.documents(kbId)
                .catch { e ->
                    MineLog.w(TAG, "观察知识库文档流失败: kbId=$kbId", e)
                    if (!isBoundNodeActive()) return@catch
                    _uiState.update { it.copy(docsLoaded = true) }
                    notifyError(e, "加载文档列表失败，请重试")
                }
                .collect { docs ->
                    if (!isBoundNodeActive()) return@collect
                    _uiState.update { it.copy(docs = docs, docsLoaded = true) }
                }
        }
    }

    fun onTabSelect(tab: Int) {
        saveNow() // 切页签先冲刷未落盘的防抖保存
        _uiState.update { it.copy(tab = tab) }
    }

    fun onNameChange(name: String) {
        _uiState.update { it.copy(name = name) }
        scheduleSave()
    }

    fun onTopKChange(value: Float) {
        _uiState.update { it.copy(topK = value.roundToInt().coerceIn(1, 20)) }
    }

    fun onTopKChangeFinished() = saveNow()

    fun onThresholdChange(value: Float) {
        _uiState.update { it.copy(threshold = value) }
    }

    fun onThresholdChangeFinished() = saveNow()

    fun onDimensionsChange(text: String) {
        _uiState.update { it.copy(dimensionsText = text.filter(Char::isDigit)) }
        scheduleSave()
    }

    // 选中或清除嵌入模型（空串 = 清除）并立即落库（换模型会产生陈旧块，同步刷新提示）
    fun onEmbeddingModelSelect(modelId: String) {
        _uiState.update { it.copy(embeddingModelId = modelId) }
        saveNow()
    }

    // 选中或清除排序模型（空串 = 清除）并立即落库
    fun onRerankModelSelect(modelId: String) {
        _uiState.update { it.copy(rerankModelId = modelId) }
        saveNow()
    }

    // SAF 选中一个文件 → 导入；解析/切块/embedding 全在 core:knowledge，文档流自动刷新状态
    fun onImportFile(fileName: String, mime: String, bytes: ByteArray) {
        if (!isBoundNodeActive()) return
        val kbId = _uiState.value.kbId
        if (kbId.isBlank()) return
        viewModelScope.launch {
            try {
                if (!isBoundNodeActive()) return@launch
                indexRepo.importFile(kbId, fileName, mime, bytes)
                if (!isBoundNodeActive()) return@launch
                refreshStaleCount()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "导入知识库文件失败: kbId=$kbId, file=$fileName", e)
                if (isBoundNodeActive()) notifyError(e, "导入文件失败，请重试")
            }
        }
    }

    fun onRenameDocument(docId: String, name: String) {
        if (!isBoundNodeActive()) return
        viewModelScope.launch {
            try {
                if (!isBoundNodeActive()) return@launch
                indexRepo.renameDocument(docId, name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "重命名文档失败: docId=$docId", e)
                if (isBoundNodeActive()) notifyError(e, "重命名文档失败，请重试")
            }
        }
    }

    fun onRetryDocument(docId: String) {
        if (!isBoundNodeActive()) return
        viewModelScope.launch {
            try {
                if (!isBoundNodeActive()) return@launch
                indexRepo.retryDocument(docId)
                if (!isBoundNodeActive()) return@launch
                refreshStaleCount()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "重试索引文档失败: docId=$docId", e)
                if (isBoundNodeActive()) notifyError(e, "重试索引失败，请重试")
            }
        }
    }

    fun onDeleteDocument(docId: String) {
        if (!isBoundNodeActive()) return
        viewModelScope.launch {
            try {
                if (!isBoundNodeActive()) return@launch
                indexRepo.deleteDocument(docId)
                if (!isBoundNodeActive()) return@launch
                refreshStaleCount()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "删除文档失败: docId=$docId", e)
                if (isBoundNodeActive()) notifyError(e, "删除文档失败，请重试")
            }
        }
    }

    fun onRebuildClick() {
        if (!isBoundNodeActive()) return
        val kbId = _uiState.value.kbId
        if (kbId.isBlank()) return
        viewModelScope.launch {
            try {
                if (!isBoundNodeActive()) return@launch
                indexRepo.rebuild(kbId)
                if (!isBoundNodeActive()) return@launch
                refreshStaleCount()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "重建知识库索引失败: kbId=$kbId", e)
                if (isBoundNodeActive()) notifyError(e, "重建索引失败，请重试")
            }
        }
    }

    private fun scheduleSave() {
        hasPendingSave = true
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            persist()
        }
    }

    private fun saveNow() {
        hasPendingSave = true
        saveJob?.cancel()
        saveJob = null
        viewModelScope.launch { persist() }
    }

    // 以库中现值为底、UI 态覆盖配置项（名称清空时保留原名，不允许存空名）；Mutex 串行化防止竞态覆盖。
    private suspend fun persist() {
        saveMutex.withLock {
            val s = _uiState.value
            if (s.kbId.isBlank()) {
                hasPendingSave = false
                return
            }
            hasPendingSave = false
            if (!isBoundNodeActive()) return
            try {
                val kb = knowledgeBaseRepo.getById(s.kbId) ?: return
                if (!isBoundNodeActive()) return
                knowledgeBaseRepo.upsert(
                    kb.copy(
                        name = s.name.trim().ifBlank { kb.name },
                        embeddingModelId = s.embeddingModelId,
                        rerankModelId = s.rerankModelId,
                        topK = s.topK,
                        threshold = s.threshold,
                        dimensions = s.dimensionsText.toIntOrNull()?.takeIf { it > 0 },
                    ),
                )
                refreshStaleCount()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "保存知识库配置失败: kbId=${s.kbId}", e)
                if (isBoundNodeActive()) notifyError(e, "保存知识库配置失败，请重试")
            }
        }
    }

    override fun onCleared() {
        val pending = hasPendingSave
        hasPendingSave = false
        saveJob?.cancel()
        saveJob = null
        val snapshot = _uiState.value
        if (pending && snapshot.kbId.isNotBlank() && isBoundNodeActive()) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                saveMutex.withLock {
                    if (!isBoundNodeActive()) return@withLock
                    try {
                        val kb = knowledgeBaseRepo.getById(snapshot.kbId) ?: return@withLock
                        if (!isBoundNodeActive()) return@withLock
                        knowledgeBaseRepo.upsert(
                            kb.copy(
                                name = snapshot.name.trim().ifBlank { kb.name },
                                embeddingModelId = snapshot.embeddingModelId,
                                rerankModelId = snapshot.rerankModelId,
                                topK = snapshot.topK,
                                threshold = snapshot.threshold,
                                dimensions = snapshot.dimensionsText.toIntOrNull()?.takeIf { it > 0 },
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "onCleared 冲刷知识库配置失败: kbId=${snapshot.kbId}", e)
                    }
                }
            }
        }
        super.onCleared()
    }

    private suspend fun refreshStaleCount() {
        if (!isBoundNodeActive()) return
        val kbId = _uiState.value.kbId
        if (kbId.isBlank()) return
        val count = try {
            indexRepo.staleCount(kbId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "统计陈旧分块失败: kbId=$kbId", e)
            return
        }
        if (!isBoundNodeActive()) return
        _uiState.update { if (it.kbId == kbId) it.copy(staleCount = count) else it }
    }

    private companion object {
        const val TAG = "KnowledgeDetailViewModel"
    }
}
