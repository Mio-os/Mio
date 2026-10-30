package com.mine.minechat.feature.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 语音配置**列表页** VM。
 *
 * ## 状态形态：单 MutableStateFlow + init 镜像仓库流
 *
 * 不用 `combine(...).stateIn(WhileSubscribed)`：那个形态在无订阅时停在 `initialValue`，
 * 单测里 `uiState.value` 永远是空表（`advanceUntilIdle` 也不会启动上游，启动前提是「有真实订阅」）。
 * 自持 StateFlow 后 `uiState.value` 恒为真值，读写都直白。
 *
 * ## 新建 = 只落名称 + 立刻跳详情
 *
 * 用户令：「新建云配置」弹窗只填名称，其余字段进详情页配。
 * 故 [onCreateConfirm] 用「名称 + 该方向默认基址/路径」建一条最小可用记录，
 * 并**通过 [pendingOpenId] 告诉页面「建好了，推这个 id 的详情页」**。
 *
 * 为什么先落库再跳、而不是「草稿态一路带到详情页」：前者 id 立即稳定（详情页按 id 读，
 * 用户返回再进不丢），后者要维护跨页面草稿通道，且中途杀进程就全丢。
 * 代价是会产生「只填了名字的空配置」——但那是用户主动建的，列表上看得见、可删。
 */
class VoiceViewModel(
    private val repo: VoiceProfilesRepository,
) : ViewModel() {

    /** 仓库流的本地镜像（唯一可信的「当前全表」）。 */
    private var profileCache: List<VoiceProfile> = emptyList()

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    /**
     * 新建成功后待打开的详情页 id（页面侧消费后调 [onPendingOpenConsumed] 清空）。
     *
     * 用一次性事件而不是「建完直接回调」：新建是 `launch` 里的挂起写库，
     * 页面拿到 id 才能导航；用 StateFlow 让重组时序无关。
     */
    private val _pendingOpenId = MutableStateFlow<String?>(null)
    val pendingOpenId: StateFlow<String?> = _pendingOpenId.asStateFlow()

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
            showCreateDialog = page.showCreateDialog,
            createKind = page.createKind,
            createName = page.createName,
            showDeleteDialog = page.showDeleteDialog,
            deleteTargetId = page.deleteTargetId,
            deleteTargetName = page.deleteTargetName,
        )
    }

    private data class PageState(
        val showCreateDialog: Boolean = false,
        val createKind: VoiceKind = VoiceKind.TTS,
        val createName: String = "",
        val showDeleteDialog: Boolean = false,
        val deleteTargetId: String = "",
        val deleteTargetName: String = "",
    )

    private fun updatePage(block: (PageState) -> PageState) {
        page = block(page)
        publish()
    }

    // ---- 新建（只填名称）----

    fun onCreateClick(kind: VoiceKind) {
        page = PageState(showCreateDialog = true, createKind = kind)
        publish()
    }

    fun onCreateNameChange(name: String) = updatePage { it.copy(createName = name) }

    fun onCreateDismiss() = updatePage { it.copy(showCreateDialog = false) }

    /**
     * 确认新建：只落名称 + 该方向默认基址/路径，随即把详情页 id 抛给页面。
     *
     * 模型留空——详情页第一件事就是让人填模型（[VoiceProfile.ready] 在模型为空时为 false，
     * 列表副标题会显示空模型，用户一眼看得出「这条还没配完」）。
     */
    fun onCreateConfirm() {
        val p = page
        if (p.createName.isBlank()) return
        val id = UUID.randomUUID().toString()
        val profile = VoiceProfile(
            id = id,
            name = p.createName.trim(),
            kind = p.createKind,
            baseUrl = VoiceProfile.defaultBaseUrl(p.createKind),
            path = VoiceProfile.defaultPath(p.createKind),
            model = "",
        )
        page = PageState()
        publish()
        viewModelScope.launch {
            repo.save(profileCache + profile)
            _pendingOpenId.value = id
        }
    }

    /** 页面完成导航后清空一次性事件。 */
    fun onPendingOpenConsumed() {
        _pendingOpenId.value = null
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
