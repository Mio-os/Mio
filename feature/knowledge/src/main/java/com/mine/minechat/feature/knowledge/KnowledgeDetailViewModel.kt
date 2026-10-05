package com.mine.minechat.feature.knowledge

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 配置改动落库防抖（对齐 LocalToolsDetailViewModel 的 300ms 先例）。 */
private const val SAVE_DEBOUNCE_MS = 300L

/**
 * 知识库详情页 ViewModel：加载库配置 + 文档流，配置改动即时防抖落库。
 * 文本抽取在 core:knowledge（DocParser），本层只经 SAF 读字节转交 [onImportFile]。
 */
class KnowledgeDetailViewModel(
    private val knowledgeBaseRepo: KnowledgeBaseRepository,
    private val indexRepo: KnowledgeIndexRepository,
    private val modelRepo: ModelRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(KnowledgeDetailUiState())
    val uiState: StateFlow<KnowledgeDetailUiState> = _uiState.asStateFlow()

    private var docsJob: Job? = null
    private var saveJob: Job? = null

    /** 进入页面加载：库配置 + 模型清单（弹层用）+ 文档流订阅 + 陈旧块统计。 */
    fun load(kbId: String) {
        viewModelScope.launch {
            val kb = knowledgeBaseRepo.getById(kbId) ?: return@launch
            val models = modelRepo.models.first()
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
            indexRepo.documents(kbId).collect { docs -> _uiState.update { it.copy(docs = docs) } }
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

    fun onEmbeddingModelClick() {
        _uiState.update { it.copy(modelSheet = KnowledgeModelSheet.EMBEDDING) }
    }

    fun onRerankModelClick() {
        _uiState.update { it.copy(modelSheet = KnowledgeModelSheet.RERANK) }
    }

    fun onModelSheetDismiss() {
        _uiState.update { it.copy(modelSheet = null) }
    }

    /** 弹层选中模型：按当前弹层类型写入对应槽位并立即落库（换模型会产生陈旧块，同步刷新提示）。 */
    fun onModelSelect(modelId: String) {
        val sheet = _uiState.value.modelSheet ?: return
        _uiState.update {
            it.copy(
                modelSheet = null,
                embeddingModelId = if (sheet == KnowledgeModelSheet.EMBEDDING) modelId else it.embeddingModelId,
                rerankModelId = if (sheet == KnowledgeModelSheet.RERANK) modelId else it.rerankModelId,
            )
        }
        saveNow()
    }

    fun onRerankClear() {
        _uiState.update { it.copy(rerankModelId = "") }
        saveNow()
    }

    /** SAF 选中一个文件 → 导入（解析/切块/embedding 全在 core:knowledge，文档流自动刷新状态）。 */
    fun onImportFile(fileName: String, mime: String, bytes: ByteArray) {
        val kbId = _uiState.value.kbId
        if (kbId.isBlank()) return
        viewModelScope.launch {
            indexRepo.importFile(kbId, fileName, mime, bytes)
            refreshStaleCount()
        }
    }

    fun onRetryDocument(docId: String) {
        viewModelScope.launch {
            indexRepo.retryDocument(docId)
            refreshStaleCount()
        }
    }

    fun onDeleteDocument(docId: String) {
        viewModelScope.launch {
            indexRepo.deleteDocument(docId)
            refreshStaleCount()
        }
    }

    fun onRebuildClick() {
        val kbId = _uiState.value.kbId
        if (kbId.isBlank()) return
        viewModelScope.launch {
            indexRepo.rebuild(kbId)
            refreshStaleCount()
        }
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            persist()
        }
    }

    private fun saveNow() {
        saveJob?.cancel()
        viewModelScope.launch { persist() }
    }

    /** 以库中现值为底、UI 态覆盖配置六项（名称清空时保留原名，不允许存空名）。 */
    private suspend fun persist() {
        val s = _uiState.value
        if (s.kbId.isBlank()) return
        val kb = knowledgeBaseRepo.getById(s.kbId) ?: return
        knowledgeBaseRepo.upsert(
            kb.copy(
                name = s.name.trim().ifBlank { kb.name },
                embeddingModelId = s.embeddingModelId,
                rerankModelId = s.rerankModelId,
                topK = s.topK,
                threshold = s.threshold,
                dimensions = s.dimensionsText.toIntOrNull()?.takeIf { it > 0 },
            )
        )
        refreshStaleCount()
    }

    private suspend fun refreshStaleCount() {
        val kbId = _uiState.value.kbId
        if (kbId.isBlank()) return
        val count = indexRepo.staleCount(kbId)
        _uiState.update { it.copy(staleCount = count) }
    }
}
