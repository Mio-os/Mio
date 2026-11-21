package com.mine.minechat.feature.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.TtsPlaybackMode
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

// 语音配置列表页 VM：镜像仓库流维护全表，提供新建（选模板→跳详情）、启用切换、删除。
class VoiceViewModel(
    private val repo: VoiceProfilesRepository,
) : ViewModel() {

    // 仓库流的本地镜像（当前全表）。
    private var profileCache: List<VoiceProfile> = emptyList()

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    // 新建成功后待打开的详情页 id（一次性事件，页面消费后清空）。
    private val _pendingOpenProfile = MutableStateFlow<VoiceProfile?>(null)
    val pendingOpenProfile: StateFlow<VoiceProfile?> = _pendingOpenProfile.asStateFlow()

    private var page = PageState()

    init {
        viewModelScope.launch {
            repo.profiles.collect { profiles ->
                profileCache = profiles
                publish()
            }
        }
    }

    private fun publish() {
        _uiState.value = VoiceUiState(
            ttsProfiles = profileCache.filter { it.kind == VoiceKind.TTS },
            asrProfiles = profileCache.filter { it.kind == VoiceKind.ASR },
            showTemplateSheet = page.showTemplateSheet,
            createKind = page.createKind,
            showDeleteDialog = page.showDeleteDialog,
            deleteTargetId = page.deleteTargetId,
            deleteTargetName = page.deleteTargetName,
        )
    }

    private data class PageState(
        val showTemplateSheet: Boolean = false,
        val createKind: VoiceKind = VoiceKind.TTS,
        val showDeleteDialog: Boolean = false,
        val deleteTargetId: String = "",
        val deleteTargetName: String = "",
    )

    private fun updatePage(block: (PageState) -> PageState) {
        page = block(page)
        publish()
    }

    // ---- 新建 ----

    fun onCreateClick(kind: VoiceKind) {
        updatePage { it.copy(createKind = kind, showTemplateSheet = true) }
    }

    fun onCreateProtocolPick(protocol: VoiceProtocol) {
        val kind = page.createKind
        if (!page.showTemplateSheet || !protocol.supports(kind)) return
        onCreateProtocolDismiss()
        val profile = VoiceProfile(
            id = UUID.randomUUID().toString(),
            name = protocol.label,
            kind = kind,
            protocol = protocol,
            ttsPlaybackMode = if (protocol == VoiceProtocol.Gemini) TtsPlaybackMode.Streaming else TtsPlaybackMode.Batch,
            baseUrl = protocol.defaultBaseUrl(kind),
            path = protocol.defaultPath(kind),
            model = if (kind == VoiceKind.TTS) protocol.defaultModel else protocol.defaultAsrModel,
            voice = if (kind == VoiceKind.TTS) protocol.defaultVoice else "",
            format = if (kind == VoiceKind.TTS) protocol.defaultTtsFormat else VoiceProfile.DEFAULT_FORMAT,
        )
        viewModelScope.launch {
            repo.save(repo.profiles.first() + profile)
            _pendingOpenProfile.value = profile
        }
    }

    fun onCreateProtocolDismiss() = updatePage { it.copy(showTemplateSheet = false) }

    // 页面完成导航后清空一次性事件。
    fun onPendingOpenConsumed() {
        _pendingOpenProfile.value = null
    }

    // ---- 启用开关 ----

    // 切换该条是否使用中：启用本条则同方向其他条全停，异方向互不影响。
    fun onToggleEnabled(profile: VoiceProfile) {
        viewModelScope.launch {
            repo.save(
                profileCache.map {
                    when {
                        it.id == profile.id -> it.copy(enabled = !profile.enabled)
                        it.kind == profile.kind -> it.copy(enabled = false)
                        else -> it
                    }
                },
            )
        }
    }

    // ---- 删除 ----

    fun onDeleteRequest(profile: VoiceProfile) = updatePage {
        it.copy(
            showDeleteDialog = true,
            deleteTargetId = profile.id,
            deleteTargetName = profile.displayName,
        )
    }

    fun onDeleteConfirm() {
        val targetId = page.deleteTargetId
        updatePage { it.copy(showDeleteDialog = false, deleteTargetId = "", deleteTargetName = "") }
        viewModelScope.launch { repo.save(profileCache.filterNot { it.id == targetId }) }
    }

    fun onDeleteDismiss() = updatePage { it.copy(showDeleteDialog = false) }
}
