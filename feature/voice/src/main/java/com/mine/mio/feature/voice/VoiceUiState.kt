package com.mine.mio.feature.voice

import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol

// 语音配置列表页状态：TTS/ASR 各一份列表，新建/删除作用于当前页签方向。
// 两份列表独立供页签切换动画按 animatedTab 各取各的。
data class VoiceUiState(
    val ttsProfiles: List<VoiceProfile> = emptyList(),
    val asrProfiles: List<VoiceProfile> = emptyList(),
    // ---- 新建流程 ----
    val showTemplateSheet: Boolean = false,
    // 新建方向（点加号时所在页签决定）。
    val createKind: VoiceKind = VoiceKind.TTS,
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
}

// 单条配置详情页状态：draft 为编辑中的值，savedName 供顶栏标题（打字不跟变）。
data class VoiceDetailUiState(
    val draft: VoiceProfile = VoiceProfile(id = ""),
    // 已落库的名称（顶栏标题用）。
    val savedName: String = "",
    val loaded: Boolean = false,
    // 引用的配置已不存在。
    val notFound: Boolean = false,
    // 未种入草稿时的加载失败/超时错误（阻断空白表单与保存）。
    val loadError: String? = null,
    val saving: Boolean = false,
) {
    val canSave: Boolean get() = !saving && draft.id.isNotBlank() && loadError == null && draft.name.isNotBlank()
}
