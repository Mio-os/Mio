package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorkEnv
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 助手·本地工具开关 VM：即时改 Assistant.localTools 并 upsert（无保存按钮）。
// 知识/工作环境/生图三组各带软引用绑定列（"" = 未绑定），同款即时 upsert。
class AssistantLocalToolsViewModel(
    private val assistantRepo: AssistantRepository,
    knowledgeBaseRepo: KnowledgeBaseRepository,
    workEnvRepo: WorkEnvRepository,
    modelRepo: ModelRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)

    // 助手行本体（出厂值）
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    // 数据面 = 出厂合成（SessionConfig.of(assistant)）；写回仍是助手行（只影响新会话）。
    val config: StateFlow<SessionConfig?> = _assistant
        .map { it?.let(SessionConfig::of) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // 知识库清单（绑定弹窗选项）。
    val knowledgeBases: StateFlow<List<KnowledgeBase>> = knowledgeBaseRepo.knowledgeBases
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 工作环境清单（绑定弹窗选项）。
    val workEnvs: StateFlow<List<WorkEnv>> = workEnvRepo.workEnvs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 生图模型清单（绑定弹窗选项，只列 IMAGE 类型）。
    val imageModels: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { models -> models.filter { it.type == ModelType.IMAGE } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _showBindDialog = MutableStateFlow(false)
    val showBindDialog: StateFlow<Boolean> = _showBindDialog.asStateFlow()

    private val _showWorkEnvBindDialog = MutableStateFlow(false)
    val showWorkEnvBindDialog: StateFlow<Boolean> = _showWorkEnvBindDialog.asStateFlow()

    private val _showImageModelBindDialog = MutableStateFlow(false)
    val showImageModelBindDialog: StateFlow<Boolean> = _showImageModelBindDialog.asStateFlow()

    fun load(assistantId: String) {
        viewModelScope.launch {
            _assistant.value = assistantRepo.getById(assistantId)
            _memoryAuto.value = assistantId.let { id ->
                runCatching { assistantRepo.assistantConfig(id).memoryAuto }.getOrNull()
            }
        }
    }

    // 助手级自动记忆开关（null = 继承全局；写助手配置行，不碰助手列）
    private val _memoryAuto = MutableStateFlow<Boolean?>(null)
    val memoryAuto: StateFlow<Boolean?> = _memoryAuto.asStateFlow()

    fun onMemoryAutoChange(enabled: Boolean) {
        val current = _assistant.value ?: return
        _memoryAuto.value = enabled
        viewModelScope.launch {
            assistantRepo.updateAssistantConfig(current.id) { it.copy(memoryAuto = enabled) }
        }
    }

    fun onToggleTool(toolId: String, enabled: Boolean) {
        val current = _assistant.value ?: return
        val newList = if (enabled) current.localTools + toolId else current.localTools - toolId
        val updated = current.copy(localTools = newList.distinct())
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }

    fun onBindKnowledgeClick() {
        _showBindDialog.value = true
    }

    fun onBindDialogDismiss() {
        _showBindDialog.value = false
    }

    // 绑定/换绑/解绑知识库（kbId "" = 解绑）。
    fun onKnowledgeBaseSelect(kbId: String) {
        _showBindDialog.value = false
        val current = _assistant.value ?: return
        val updated = current.copy(knowledgeBaseId = kbId)
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }

    fun onBindWorkEnvClick() {
        _showWorkEnvBindDialog.value = true
    }

    fun onWorkEnvBindDialogDismiss() {
        _showWorkEnvBindDialog.value = false
    }

    // 绑定/换绑/解绑工作环境（envId "" = 解绑）。
    fun onWorkEnvSelect(envId: String) {
        _showWorkEnvBindDialog.value = false
        val current = _assistant.value ?: return
        val updated = current.copy(workenvId = envId)
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }

    fun onBindImageModelClick() {
        _showImageModelBindDialog.value = true
    }

    fun onImageModelBindDialogDismiss() {
        _showImageModelBindDialog.value = false
    }

    // 绑定/换绑/解绑生图模型（modelId "" = 解绑）。
    fun onImageModelSelect(modelId: String) {
        _showImageModelBindDialog.value = false
        val current = _assistant.value ?: return
        val updated = current.copy(imageModelId = modelId)
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }
}
