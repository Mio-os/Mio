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

/**
 * 助手·本地工具开关：即时改 [Assistant.localTools] 并 upsert（照 AssistantEditViewModel 的即时编辑套路）。
 * 知识组附带「绑定知识库」：软引用列 [Assistant.knowledgeBaseId]（"" = 未绑定），同款即时 upsert。
 * 工作环境组同款「绑定工作环境」：软引用列 [Assistant.workenvId]（照知识库先例）。
 * 生图组同款「绑定生图模型」：软引用列 [Assistant.imageModelId]（列表只出 IMAGE 类型——`chatSelectable` 只留 CHAT，
 * 弹窗自过滤；删模型由 clearOrphanModelRefs 主动清空，工具查到悬空报可读错误）。
 */
class AssistantLocalToolsViewModel(
    private val assistantRepo: AssistantRepository,
    knowledgeBaseRepo: KnowledgeBaseRepository,
    workEnvRepo: WorkEnvRepository,
    modelRepo: ModelRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)

    /** 助手行本体（出厂值；分区组件只吃 [config] 投影，单测/宿主需要原行时读这里）。 */
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    /**
     * 数据面 = 出厂合成（#54 参数化：分区组件吃 [SessionConfig]——本页喂 `SessionConfig.of(assistant)`，
     * 语义与旧直读助手行完全一致）；写回仍是助手行（出厂值，只影响新会话）。
     */
    val config: StateFlow<SessionConfig?> = _assistant
        .map { it?.let(SessionConfig::of) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 知识库清单（绑定弹窗选项）。 */
    val knowledgeBases: StateFlow<List<KnowledgeBase>> = knowledgeBaseRepo.knowledgeBases
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 工作环境清单（绑定弹窗选项）。 */
    val workEnvs: StateFlow<List<WorkEnv>> = workEnvRepo.workEnvs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 生图模型清单（绑定弹窗选项，只列 IMAGE 类型；名字解析仍可用全量清单查 providerName 展示）。 */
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

    /** 绑定/换绑/解绑（[modelId] "" = 解绑）：删模型由 clearOrphanModelRefs 主动清空，工具侧悬空兜底报可读错误（双保险）。 */
    fun onImageModelSelect(modelId: String) {
        _showImageModelBindDialog.value = false
        val current = _assistant.value ?: return
        val updated = current.copy(imageModelId = modelId)
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }
}
