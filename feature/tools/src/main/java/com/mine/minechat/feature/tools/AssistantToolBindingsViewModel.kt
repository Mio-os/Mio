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
import com.mine.minechat.core.model.WorkEnv
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 助手·工具绑定 VM（#67：原助手·本地工具开关页的**绑定三件**剥离至此——工具开关已全局化〔池子〕，
 * 但知识库 / 工作环境 / 生图模型是**助手级运行资源绑定**（Assistant.knowledgeBaseId/workenvId/imageModelId
 * 软引用列），随助手走不随池子走）：
 * - 知识库 → search_knowledge 的检索桶；工作环境 → workenv_* 十四件套的容器；生图模型 → generate_image 的执行模型。
 * - 即时 upsert（酒馆式换绑，无保存按钮）；"" = 解绑。
 * - 删库/删区/删模型不动此列：工具查不到报可读错误（悬空兜底双保险）。
 */
class AssistantToolBindingsViewModel(
    private val assistantRepo: AssistantRepository,
    knowledgeBaseRepo: KnowledgeBaseRepository,
    workEnvRepo: WorkEnvRepository,
    modelRepo: ModelRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    /** 知识库清单（绑定弹窗选项）。 */
    val knowledgeBases: StateFlow<List<KnowledgeBase>> = knowledgeBaseRepo.knowledgeBases
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 工作环境清单（绑定弹窗选项）。 */
    val workEnvs: StateFlow<List<WorkEnv>> = workEnvRepo.workEnvs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 生图模型清单（绑定弹窗选项，只列 IMAGE 类型）。 */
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
        viewModelScope.launch { _assistant.value = assistantRepo.getById(assistantId) }
    }

    fun onBindKnowledgeClick() {
        _showBindDialog.value = true
    }

    fun onBindDialogDismiss() {
        _showBindDialog.value = false
    }

    /** 绑定/换绑/解绑（[kbId] "" = 解绑）：删库不动此列，工具查不到即报未绑定。 */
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

    /** 绑定/换绑/解绑（[envId] "" = 解绑）：删区不动此列，工具查不到即报「已删除，请重新绑定」。 */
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

    /** 绑定/换绑/解绑（[modelId] "" = 解绑）：删模型由 clearOrphanModelRefs 主动清空，工具侧悬空兜底报可读错误。 */
    fun onImageModelSelect(modelId: String) {
        _showImageModelBindDialog.value = false
        val current = _assistant.value ?: return
        val updated = current.copy(imageModelId = modelId)
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }
}
