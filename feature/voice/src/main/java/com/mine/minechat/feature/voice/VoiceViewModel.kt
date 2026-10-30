package com.mine.minechat.feature.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 语音配置页 VM。
 *
 * ## 状态形态：单个 MutableStateFlow，而不是 combine + stateIn
 *
 * 前一版用 `combine(profiles, page).stateIn(WhileSubscribed)`，好处是声明式；但它有个
 * **实测代价**：`WhileSubscribed` 的 StateFlow 在无订阅时停在 `initialValue`，
 * 单测里 `uiState.value` 永远是空表——`first()` 拿到 initialValue、`advanceUntilIdle()`
 * 也不会启动上游（启动前提是「有真实订阅」）。测试要额外套一层 Unconfined 收集才准，
 * 且稍不注意就得到假绿/假红。
 *
 * 现在改为：**VM 自持一个 StateFlow，`init` 里启动一个收集器把仓库流镜像进来**。
 * 好处是 `uiState.value` 任何时候都是真值（不需要有人在收集），读写都直白。
 * 代价是 VM 生命周期内恒有一个收集（`viewModelScope` 随 VM 销毁，可接受——
 * 这个页面本来就只在打开时存在）。
 *
 * ## 写口一律「整体回写」
 *
 * 仓库只有 [VoiceProfilesRepository.save]，故增删改都是「取当前全表 → 改一处 → 整体写」。
 * ⚠ 取当前值必须用 [profileCache]（收集器镜像的本地快照），**不能用 `uiState.value.profiles`**
 * ——后者含 UI 态、且在某些时序下可能尚未镜像完成。
 */
class VoiceViewModel(
    private val repo: VoiceProfilesRepository,
) : ViewModel() {

    /** 仓库流的本地镜像（唯一可信的「当前全表」）。 */
    private var profileCache: List<VoiceProfile> = emptyList()

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    /** 页面私有态（不落盘）：弹窗开关与新建草稿。 */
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
            createModel = page.createModel,
            createBaseUrl = page.createBaseUrl,
            createApiKey = page.createApiKey,
            showDeleteDialog = page.showDeleteDialog,
            deleteTargetId = page.deleteTargetId,
            deleteTargetName = page.deleteTargetName,
        )
    }

    private data class PageState(
        val showCreateDialog: Boolean = false,
        val createKind: VoiceKind = VoiceKind.TTS,
        val createName: String = "",
        val createModel: String = "",
        val createBaseUrl: String = "",
        val createApiKey: String = "",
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
        page = PageState(showCreateDialog = true, createKind = kind)
        publish()
    }

    fun onCreateNameChange(name: String) = updatePage { it.copy(createName = name) }

    fun onCreateModelChange(model: String) = updatePage { it.copy(createModel = model) }

    fun onCreateBaseUrlChange(url: String) = updatePage { it.copy(createBaseUrl = url) }

    fun onCreateApiKeyChange(key: String) = updatePage { it.copy(createApiKey = key) }

    fun onCreateDismiss() = updatePage { it.copy(showCreateDialog = false) }

    /**
     * 确认新建：空字段补成该方向默认值后落盘。
     *
     * `id` 用完整 UUID v4（与全仓「万物上 UUID」口径一致）。
     */
    fun onCreateConfirm() {
        val p = page
        if (p.createName.isBlank() || p.createModel.isBlank()) return
        val profile = VoiceProfile(
            id = UUID.randomUUID().toString(),
            name = p.createName.trim(),
            kind = p.createKind,
            baseUrl = p.createBaseUrl.trim().ifBlank { VoiceProfile.defaultBaseUrl(p.createKind) },
            apiKey = p.createApiKey.trim(),
            path = VoiceProfile.defaultPath(p.createKind),
            model = p.createModel.trim(),
            voice = "",
            format = VoiceProfile.DEFAULT_FORMAT,
            maxCharsPerSegment = VoiceProfile.DEFAULT_MAX_CHARS_PER_SEGMENT,
        )
        // 先清草稿再落盘：确认即关窗，不必等 IO
        page = PageState()
        publish()
        viewModelScope.launch { repo.save(profileCache + profile) }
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

    // ---- 编辑 ----

    /**
     * 更新单条（按 id 定位，整体回写）。
     *
     * 编辑页暂未做，但这里是它的唯一写口——将来加编辑页只需接上。
     */
    fun onProfileUpdate(updated: VoiceProfile) {
        viewModelScope.launch {
            repo.save(profileCache.map { if (it.id == updated.id) updated else it })
        }
    }
}
