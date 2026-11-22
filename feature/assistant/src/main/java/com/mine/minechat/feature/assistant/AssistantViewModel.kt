package com.mine.minechat.feature.assistant

import kotlinx.coroutines.CancellationException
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

    // 新建助手：仅名称（+ 默认模型）落库；onCreated 回传新 id 供跳转详情。
    fun onCreate(name: String, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val newId = UUID.randomUUID().toString()
        assistantRepo.upsert(
            Assistant(
                id = newId,
                name = name,
                avatar = "",
                modelId = modelRepo.models.first().firstOrNull()?.id.orEmpty(),
            )
        )
        onCreated(newId)
    }

    fun onCreateFromCard(card: ParsedCharacterCard, onFailed: () -> Unit, onCreated: (String) -> Unit) =
        viewModelScope.launch {
            val newId = try {
                cardImport.import(card, modelId = modelRepo.models.first().firstOrNull()?.id.orEmpty())
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                onFailed()
                return@launch
            }
            onCreated(newId)
        }

    // 复制助手：新副本名称加「（副本）」后缀落库。
    fun onCopy(id: String) = viewModelScope.launch { assistantRepo.copy(id) }

    // 导出暂存 JSON：放 VM 而非 Screen remember（SAF 后台销毁重建会丢 remember 状态）。
    private var pendingExportJson: String? = null

    // 导出第一段：助手 + 私有书/正则序列化为 V2 卡 JSON 暂存，文件名回传 Screen 拉起 SAF。
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val assistant = assistantRepo.getById(id) ?: return@launch
        val book = worldBookRepo.getPrivateForAssistant(id).firstOrNull()
        val scripts = regexRepo.getPrivateForAssistant(id)
        pendingExportJson = CharacterCardWriter.toPrettyJson(assistant, book, scripts)
        onReady("${assistant.name}.json")
    }

    // 导出第二段（SAF 回调）：取出暂存 JSON（即取即清）写入用户选定 Uri。
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson ?: return false
        pendingExportJson = null
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
        return true
    }

    // 删除助手（级联删会话 + 记忆域 + 选中指针回落）：级联在 core:domain AssistantDeletion。
    fun onDelete(id: String) = viewModelScope.launch { deletion.delete(id) }
}