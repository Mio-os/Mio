package com.mine.mio.feature.assistant

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.assistant.AssistantCardImport
import com.mine.mio.core.domain.assistant.AssistantDeletion
import com.mine.mio.core.domain.prompt.card.CharacterCardWriter
import com.mine.mio.core.domain.prompt.card.ParsedCharacterCard
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.model.log.MineLog
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AssistantViewModel(
    private val assistantRepo: AssistantRepository,
    private val regexRepo: RegexRepository,
    private val cardImport: AssistantCardImport,
    private val deletion: AssistantDeletion,
) : ViewModel() {

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    val uiState: StateFlow<AssistantUiState> = assistantRepo.assistants
        .catch { e ->
            MineLog.w(TAG, "observe assistants failed", e)
            _errors.tryEmit(formatAssistantError(e, "加载助手列表失败"))
            emit(emptyList())
        }
        .map { assistants ->
            AssistantUiState(
                assistants = assistants.map { a ->
                    AssistantListItem(
                        id = a.id,
                        name = a.name,
                        avatar = a.avatar,
                        modelName = "",
                        isDefault = a.id == DEFAULT_ASSISTANT_ID,
                    )
                },
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AssistantUiState(loaded = false))

    // 新建助手：仅名称落库；onCreated 回传新 id 供跳转详情。
    fun onCreate(name: String, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        try {
            val newId = UUID.randomUUID().toString()
            assistantRepo.upsert(
                Assistant(
                    id = newId,
                    name = name,
                    avatar = "",
                ),
            )
            onCreated(newId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "create assistant failed", e)
            _errors.tryEmit(formatAssistantError(e, "新建助手失败"))
        }
    }

    fun onCreateFromCard(card: ParsedCharacterCard, onFailed: () -> Unit, onCreated: (String) -> Unit) =
        viewModelScope.launch {
            val newId = try {
                cardImport.import(card)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                MineLog.w(TAG, "import assistant card failed", failure)
                onFailed()
                return@launch
            }
            onCreated(newId)
        }

    // 复制助手：新副本名称加「（副本）」后缀落库。
    fun onCopy(id: String) = viewModelScope.launch {
        try {
            assistantRepo.copy(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "copy assistant failed: id=$id", e)
            _errors.tryEmit(formatAssistantError(e, "复制助手失败"))
        }
    }

    // 导出暂存 JSON：放 VM 而非 Screen remember（SAF 后台销毁重建会丢 remember 状态）；跨 IO 线程读写用原子引用。
    private val pendingExportJson = AtomicReference<String?>(null)

    // 导出第一段：助手 + 私有正则序列化为 V2 卡 JSON 暂存，文件名回传 Screen 拉起 SAF。
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        try {
            val assistant = assistantRepo.getById(id) ?: return@launch
            val scripts = regexRepo.getPrivateForAssistant(id)
            pendingExportJson.set(CharacterCardWriter.toPrettyJson(assistant, scripts))
            onReady("${assistant.name}.json")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "export assistant prepare failed: id=$id", e)
            _errors.tryEmit(formatAssistantError(e, "导出助手失败"))
        }
    }

    // 导出第二段（SAF 回调）：取出暂存 JSON（即取即清）写入用户选定 Uri。
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson.getAndSet(null) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
            true
        } catch (e: Exception) {
            MineLog.w(TAG, "write assistant export failed: uri=$uri", e)
            false
        }
    }

    // 删除助手：级联逻辑在 core:domain AssistantDeletion。
    fun onDelete(id: String) = viewModelScope.launch {
        try {
            deletion.delete(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "delete assistant failed: id=$id", e)
            _errors.tryEmit(formatAssistantError(e, "删除助手失败"))
        }
    }

    private companion object {
        const val TAG = "AssistantViewModel"
    }
}

internal fun formatAssistantError(error: Throwable, fallback: String): String {
    val detail = error.message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    return detail.ifEmpty { fallback }
}