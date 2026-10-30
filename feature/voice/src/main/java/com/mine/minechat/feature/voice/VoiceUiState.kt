package com.mine.minechat.feature.voice

import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile

/**
 * 语音配置页状态：**列表 + 弹窗开关**（与提供商列表页同构）。
 *
 * 每个页签（合成 / 识别）各自一份列表；新建/删除/编辑都作用于「当前页签的方向」。
 *
 * ## 为什么侧栏是「按页签可寻址」
 *
 * 骨架 `SettingsTabsPage` 的页签切换 = `AnimatedContent` 同时跑两份内容，
 * 离场副本拿旧字号、进场副本拿新字号。若两边都读「当前页签」这一单一投影，
 * 离场那页会在点击瞬间被换成新页签的数据（内容原地蒸发/冒出，然后才滑一段空动画）。
 * 故 [ttsProfiles] / [asrProfiles] 两份**独立**列表，内容按 `animatedTab` 取。
 */
data class VoiceUiState(
    val ttsProfiles: List<VoiceProfile> = emptyList(),
    val asrProfiles: List<VoiceProfile> = emptyList(),
    // ---- 新建弹窗 ----
    val showCreateDialog: Boolean = false,
    /** 新建弹窗当前方向（点加号时所在页签决定）。 */
    val createKind: VoiceKind = VoiceKind.TTS,
    val createName: String = "",
    val createModel: String = "",
    val createBaseUrl: String = "",
    val createApiKey: String = "",
    // ---- 删除确认 ----
    val showDeleteDialog: Boolean = false,
    val deleteTargetId: String = "",
    val deleteTargetName: String = "",
) {
    /** 当前方向的列表。 */
    fun profilesOf(kind: VoiceKind): List<VoiceProfile> = when (kind) {
        VoiceKind.TTS -> ttsProfiles
        VoiceKind.ASR -> asrProfiles
    }

    /** 新建是否可提交：名称与模型都要有（其余可留空走默认）。 */
    val canCreate: Boolean get() = createName.isNotBlank() && createModel.isNotBlank()
}
