package com.mine.minechat.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.model.Assistant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

// 助手详情中枢 VM：确保助手 id 存在并镜像实时 assistant；编辑都在子页各自即时 upsert。
class AssistantDetailViewModel(
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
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
                        systemPrompt = "",
                        modelId = modelRepo.models.first().firstOrNull()?.id.orEmpty(),
                    ),
                )
                newId
            }
            _id.value = id
        }
    }

    private companion object {
        // 新建助手的默认名（数据种子，与 BootstrapService 的「默认助手」同惯例，不进 strings.xml）。
        const val NEW_ASSISTANT_NAME = "新助手"
    }
}