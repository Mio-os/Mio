package com.mine.mio.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.model.Assistant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

// 助手详情中枢 VM：确保助手 id 存在、镜像实时 assistant，并支持直接在详情页更换头像。
class AssistantDetailViewModel(
    private val assistantRepo: AssistantRepository,
) : ViewModel() {

    private val _id = MutableStateFlow<String?>(null)

    val uiState: StateFlow<AssistantDetailUiState> = combine(
        assistantRepo.assistants,
        _id,
    ) { list, id ->
        AssistantDetailUiState(
            id = id,
            assistant = id?.let { current -> list.firstOrNull { it.id == current } },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AssistantDetailUiState())

    // 载入助手；id 为空则新建落库，保证后续子页必有 id。
    fun load(assistantId: String?) {
        if (_id.value != null) return
        viewModelScope.launch {
            val id = assistantId ?: run {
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
        }
    }

    fun onAvatarChange(path: String) {
        val current = uiState.value.assistant ?: return
        if (current.avatar == path) return
        viewModelScope.launch { assistantRepo.upsert(current.copy(avatar = path)) }
    }

    private companion object {
        const val NEW_ASSISTANT_NAME = "新助手"
    }
}