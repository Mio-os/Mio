package com.mine.minechat.feature.assistant

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.assistant.AssistantCardImport
import com.mine.minechat.core.domain.assistant.AssistantDeletion
import com.mine.minechat.core.model.DEFAULT_ASSISTANT_ID
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.prompt.card.CharacterCardWriter
import com.mine.minechat.core.domain.prompt.card.ParsedCharacterCard
import com.mine.minechat.core.model.Assistant
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

class AssistantViewModel(
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val worldBookRepo: WorldBookRepository,
    private val regexRepo: RegexRepository,
    private val cardImport: AssistantCardImport,
    private val deletion: AssistantDeletion,
) : ViewModel() {

    val uiState: StateFlow<AssistantUiState> = combine(
        assistantRepo.assistants,
        modelRepo.models,
    ) { assistants, models ->
        AssistantUiState(
            assistants = assistants.map { a ->
                AssistantListItem(
                    id = a.id,
                    name = a.name,
                    avatar = a.avatar,
                    modelName = models.firstOrNull { it.id == a.modelId }?.displayName ?: a.modelId,
                    isDefault = a.id == DEFAULT_ASSISTANT_ID,
                )
            }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AssistantUiState())

    /** 新建助手：仅名称（+ 默认模型）落库，其余角色卡字段留空；onCreated 回传新 id 供跳转详情。 */
    fun onCreate(name: String, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val newId = UUID.randomUUID().toString()
        assistantRepo.upsert(
            Assistant(
                id = newId,
                name = name,
                avatar = "",
                systemPrompt = "",
                modelId = modelRepo.models.first().firstOrNull()?.id.orEmpty(),
            )
        )
        onCreated(newId)
    }

    /**
     * 导入角色卡建助手（PNG tEXt/zTXt/iTXt 或 JSON 的 V1/V2/V3 的解析产物）：级联在
     * core:domain AssistantCardImport（16 字段 + 内嵌书/正则私有化 + 书/脚本 id 本机重生成）；
     * 模型 id 本机解析（库中第一个模型）传入。onCreated 回传新 id 供跳转详情。
     */
    fun onCreateFromCard(card: ParsedCharacterCard, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val newId = cardImport.import(card, modelId = modelRepo.models.first().firstOrNull()?.id.orEmpty())
        onCreated(newId)
    }

    /** 复制助手：新副本名称加「（副本）」后缀落库。 */
    fun onCopy(id: String) = viewModelScope.launch { assistantRepo.copy(id) }

    /**
     * 导出暂存：序列化好的 V2 卡 JSON 文本。放 VM 字段而非 Screen remember——
     * SAF 文件选择器（CreateDocument）是独立 Activity，宿主页在后台被销毁重建后
     * remember 归零 → 0 字节空文件（预设导出原缺陷同款根因）；VM 随导航条目存活。
     */
    private var pendingExportJson: String? = null

    /**
     * 导出第一段（角色卡 JSON，2026-10-02 D1/D3 决议）：助手 16 卡字段 + 私有世界书
     * （单内置书语义，firstOrNull）+ 私有正则脚本，经 [CharacterCardWriter] 序列化为
     * V2 卡（内嵌 data.character_book / data.extensions.regex_scripts），暂存
     * [pendingExportJson]，文件名回传 Screen 拉起 SAF 选择器。
     * 全局引用项不随行（各自走全局库的独立导出）。
     */
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val assistant = assistantRepo.getById(id) ?: return@launch
        val book = worldBookRepo.getPrivateForAssistant(id).firstOrNull()
        val scripts = regexRepo.getPrivateForAssistant(id)
        pendingExportJson = CharacterCardWriter.toPrettyJson(assistant, book, scripts)
        onReady("${assistant.name}.json")
    }

    /**
     * 导出第二段（SAF 回调）：取出暂存 JSON（即取即清）写入用户选定 Uri。
     * 返回 false = 无暂存 / 输出流打不开；写入抛异常原样上抛——由 Screen 捕获并提示条告知。
     */
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson ?: return false
        pendingExportJson = null
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
        return true
    }

    /** 删除助手（级联删其全部会话 + 角色记忆域 + 选中指针回落，M2-5）：级联在 core:domain AssistantDeletion。 */
    fun onDelete(id: String) = viewModelScope.launch { deletion.delete(id) }
}