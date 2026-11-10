package com.mine.minechat.feature.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

// 语音配置列表页 VM：镜像仓库流维护全表，提供新建（选协议→取名→跳详情）、启用切换、删除。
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
            createStage = page.createStage,
            createKind = page.createKind,
            createProtocol = page.createProtocol,
            createName = page.createName,
            showDeleteDialog = page.showDeleteDialog,
            deleteTargetId = page.deleteTargetId,
            deleteTargetName = page.deleteTargetName,
        )
    }

    private data class PageState(
        val createStage: VoiceCreateStage = VoiceCreateStage.None,
        val createKind: VoiceKind = VoiceKind.TTS,
        val createProtocol: VoiceProtocol = VoiceProtocol.DEFAULT,
        val createName: String = "",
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
        val usable = VoiceProtocol.entries.filter { it.supports(kind) }
        // 单协议方向没有可选的，直接进名称弹窗
        page = PageState(
            createStage = if (usable.size > 1) VoiceCreateStage.Protocol else VoiceCreateStage.Name,
            createKind = kind,
            createProtocol = usable.first(),
        )
        publish()
    }

    // 弹层选定协议，转入名称弹窗。
    fun onCreateProtocolPick(protocol: VoiceProtocol) = updatePage {
        it.copy(createStage = VoiceCreateStage.Name, createProtocol = protocol)
    }

    // 关掉协议弹层 = 放弃新建。
    fun onCreateProtocolDismiss() = updatePage { it.copy(createStage = VoiceCreateStage.None) }

    fun onCreateNameChange(name: String) = updatePage { it.copy(createName = name) }

    // 关掉名称弹窗 = 放弃新建。
    fun onCreateNameDismiss() = updatePage { it.copy(createStage = VoiceCreateStage.None) }

    // 确认新建：按所选协议自动填服务地址/路径，模型留空待详情页配。
    fun onCreateConfirm() {
        val p = page
        if (p.createStage != VoiceCreateStage.Name) return
        if (p.createName.isBlank()) return
        val id = UUID.randomUUID().toString()
        val profile = VoiceProfile(
            id = id,
            name = p.createName.trim(),
            kind = p.createKind,
            protocol = p.createProtocol,
            baseUrl = p.createProtocol.defaultBaseUrl(p.createKind),
            path = p.createProtocol.defaultPath(p.createKind),
            model = "",
        )
        page = PageState()
        publish()
        viewModelScope.launch {
            repo.save(profileCache + profile)
            _pendingOpenProfile.value = profile
        }
    }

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
