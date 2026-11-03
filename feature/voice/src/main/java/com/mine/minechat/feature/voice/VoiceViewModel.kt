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

/**
 * 语音配置**列表页** VM。
 *
 * ## 状态形态：单 MutableStateFlow + init 镜像仓库流
 *
 * 不用 `combine(...).stateIn(WhileSubscribed)`：那个形态在无订阅时停在 `initialValue`，
 * 单测里 `uiState.value` 永远是空表（`advanceUntilIdle` 也不会启动上游，启动前提是「有真实订阅」）。
 * 自持 StateFlow 后 `uiState.value` 恒为真值，读写都直白。
 *
 * ## 新建 = 选协议 + 填名称 + 立刻跳详情
 *
 * 用户令（2026-10-31）：**点加号先弹底部协议弹层**（识别：OpenAI 兼容 / 小米 MiMo；合成只有 OpenAI 兼容
 * ⇒ 跳过该步），选完再进名称弹窗。协议**创建即定型**，与提供商 API 格式同口径。
 * 服务地址 / 路径按所选协议**当场填好**（不再有「服务地址 / 自定义服务地址」两处），
 * 其余字段进详情页配。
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

    // ---- 新建（第一步：底部弹层选协议；第二步：输名称）----

    fun onCreateClick(kind: VoiceKind) {
        val usable = VoiceProtocol.entries.filter { it.supports(kind) }
        // 该方向只有一个协议就没有可选的，直接进名称弹窗——摆一条单选弹层只会空转一次点击
        // （当前 TTS/ASR 都是两协议，均先弹协议层）
        page = PageState(
            createStage = if (usable.size > 1) VoiceCreateStage.Protocol else VoiceCreateStage.Name,
            createKind = kind,
            createProtocol = usable.first(),
        )
        publish()
    }

    /** 底部弹层选定协议 → 转入名称弹窗（协议已定型）。 */
    fun onCreateProtocolPick(protocol: VoiceProtocol) = updatePage {
        it.copy(createStage = VoiceCreateStage.Name, createProtocol = protocol)
    }

    /** 关掉协议弹层 = 放弃新建。 */
    fun onCreateProtocolDismiss() = updatePage { it.copy(createStage = VoiceCreateStage.None) }

    fun onCreateNameChange(name: String) = updatePage { it.copy(createName = name) }

    /** 关掉名称弹窗 = 放弃新建（协议也已选，不保留草稿）。 */
    fun onCreateNameDismiss() = updatePage { it.copy(createStage = VoiceCreateStage.None) }

    /**
     * 确认新建：按**所选协议**填好服务地址 / 路径（自动填充，不再有第二个自定义地址框），
     * 模型留空——详情页第一件事就是让人填模型（[VoiceProfile.ready] 在模型为空时为 false，
     * 列表副标题会显示空模型，用户一眼看得出「这条还没配完」）。
     */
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
            _pendingOpenId.value = id
        }
    }

    /** 页面完成导航后清空一次性事件。 */
    fun onPendingOpenConsumed() {
        _pendingOpenId.value = null
    }

    // ---- 启用开关 ----

    /**
     * 三点里的「启用 / 未启用」：切换该条是否**正在使用**。
     *
     * - 未启用 → 点「启用」：本条启用，**同方向其他条全部停用**（每方向至多一条使用中）；
     * - 启用中 → 点「未启用」：本条停用，该方向无使用中条目（语音输入将提示去启用）。
     * 异方向（TTS↔ASR）互不影响。
     */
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
