package com.mine.mio.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.log.MineLog
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 助手详情中枢 VM：确保助手 id 存在、镜像实时 assistant，并支持直接在详情页更换头像。
class AssistantDetailViewModel(
    private val assistantRepo: AssistantRepository,
) : ViewModel() {

    private val _id = MutableStateFlow<String?>(null)
    private var loadJob: Job? = null
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    val uiState: StateFlow<AssistantDetailUiState> = combine(
        assistantRepo.assistants.catch { e ->
            MineLog.w(TAG, "observe assistants failed", e)
            _errors.tryEmit(formatAssistantError(e, "加载助手失败"))
            emit(emptyList())
        },
        _id,
    ) { list, id ->
        AssistantDetailUiState(
            id = id,
            assistant = id?.let { current -> list.firstOrNull { it.id == current } },
        )
    }.catch { e ->
        MineLog.w(TAG, "combine assistant detail failed", e)
        _errors.tryEmit(formatAssistantError(e, "加载助手详情失败"))
        emit(AssistantDetailUiState(id = _id.value))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AssistantDetailUiState())

    // 载入助手；id 为空/空白则新建落库，保证后续子页必有 id；in-flight loadJob 去重防并发双建。
    fun load(assistantId: String?) {
        if (_id.value != null || loadJob?.isActive == true) return
        val normalizedId = assistantId?.takeIf { it.isNotBlank() }
        loadJob = viewModelScope.launch {
            try {
                val id = normalizedId ?: run {
                    val newId = UUID.randomUUID().toString()
                    assistantRepo.upsert(
                        Assistant(
                            id = newId,
                            name = NEW_ASSISTANT_NAME,
                            avatar = "",
                        ),
                    )
                    newId
                }
                _id.value = id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "load assistant failed: assistantId=$assistantId", e)
                _errors.tryEmit(formatAssistantError(e, "加载助手失败"))
            }
        }
    }

    fun onAvatarChange(path: String) {
        val current = uiState.value.assistant ?: return
        if (current.avatar == path) return
        viewModelScope.launch {
            try {
                assistantRepo.upsert(current.copy(avatar = path))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "update assistant avatar failed: id=${current.id}", e)
                _errors.tryEmit(formatAssistantError(e, "更新头像失败"))
            }
        }
    }

    private companion object {
        const val TAG = "AssistantDetailViewModel"
        const val NEW_ASSISTANT_NAME = "新助手"
    }
}