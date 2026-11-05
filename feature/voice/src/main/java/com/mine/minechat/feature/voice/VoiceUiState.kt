package com.mine.minechat.feature.voice

import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol

// 新建流程两步：Protocol = 底部协议弹层，Name = 名称弹窗。
enum class VoiceCreateStage { None, Protocol, Name }

// 语音配置列表页状态：TTS/ASR 各一份列表，新建/删除作用于当前页签方向。
// 两份列表独立供页签切换动画按 animatedTab 各取各的。
data class VoiceUiState(
    val ttsProfiles: List<VoiceProfile> = emptyList(),
    val asrProfiles: List<VoiceProfile> = emptyList(),
    // ---- 新建流程 ----
    val createStage: VoiceCreateStage = VoiceCreateStage.None,
    // 新建方向（点加号时所在页签决定）。
    val createKind: VoiceKind = VoiceKind.TTS,
    // 新建时选中的协议（创建即定型）。
    val createProtocol: VoiceProtocol = VoiceProtocol.DEFAULT,
    val createName: String = "",
    // ---- 删除确认 ----
    val showDeleteDialog: Boolean = false,
    val deleteTargetId: String = "",
    val deleteTargetName: String = "",
) {
    // 当前方向的列表。
    fun profilesOf(kind: VoiceKind): List<VoiceProfile> = when (kind) {
        VoiceKind.TTS -> ttsProfiles
        VoiceKind.ASR -> asrProfiles
    }

    // 新建时可选的协议 = 该方向支持的。
    val createProtocols: List<VoiceProtocol>
        get() = VoiceProtocol.entries.filter { it.supports(createKind) }

    // 名称弹窗是否可提交。
    val canCreate: Boolean get() = createName.isNotBlank()
}

// 单条配置详情页状态：draft 为编辑中的值，savedName 供顶栏标题（打字不跟变）。
data class VoiceDetailUiState(
    val draft: VoiceProfile = VoiceProfile(id = ""),
    // 已落库的名称（顶栏标题用）。
    val savedName: String = "",
    val loaded: Boolean = false,
    // 引用的配置已不存在。
    val notFound: Boolean = false,
) {
    val canSave: Boolean get() = draft.name.isNotBlank()
}
