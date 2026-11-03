package com.mine.minechat.feature.voice

import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol

/**
 * 新建流程的两步状态（用户令 2026-10-31：**点加号 = 先出底部弹层选协议，选完再输名称**）。
 *
 * - [Protocol]：底部协议选择弹层（该方向协议多于一个时出现——TTS/ASR 各两项）；
 * - [Name]：名称输入弹窗（此时协议已定，创建即定型）。
 */
enum class VoiceCreateStage { None, Protocol, Name }

/**
 * 语音配置**列表页**状态（与提供商列表页同构）。
 *
 * 每个页签（合成 / 识别）各自一份列表；新建/删除都作用于「当前页签的方向」。
 *
 * ## 新建两步：先协议、后名称
 *
 * 点加号 → 底部弹层选协议（[createStage] = [VoiceCreateStage.Protocol]）→ 名称弹窗
 * （[VoiceCreateStage.Name]）。2026-11-04 起 TTS 也有两协议（OpenAI 兼容 + 小米 MiMo），
 * 两方向同款两步流。其余字段（模型/服务地址/密钥）全部进详情页再配。
 *
 * ## 为什么两份列表
 *
 * 骨架页签切换 = 两份内容同时在场（离场拿旧字号、进场拿新字号）。若两边都读
 * 「当前页签」这一单一投影，离场那页会在点击瞬间被换成新页签的数据。故
 * [ttsProfiles] / [asrProfiles] 独立，内容按 `animatedTab` 取。
 */
data class VoiceUiState(
    val ttsProfiles: List<VoiceProfile> = emptyList(),
    val asrProfiles: List<VoiceProfile> = emptyList(),
    // ---- 新建流程（先选协议、再取名）----
    val createStage: VoiceCreateStage = VoiceCreateStage.None,
    /** 新建方向（点加号时所在页签决定）。 */
    val createKind: VoiceKind = VoiceKind.TTS,
    /** 新建时选中的协议（创建即定型）。 */
    val createProtocol: VoiceProtocol = VoiceProtocol.DEFAULT,
    val createName: String = "",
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

    /** 新建时可选的协议 = 该方向支持的那些（TTS 只有 OpenAI 兼容 ⇒ 跳过选择弹层）。 */
    val createProtocols: List<VoiceProtocol>
        get() = VoiceProtocol.entries.filter { it.supports(createKind) }

    /** 名称弹窗是否可提交：只要名称（其余进详情页配）。 */
    val canCreate: Boolean get() = createName.isNotBlank()
}

/**
 * 单条配置的**详情页**状态。
 *
 * 字段可编辑态与已落库态分开：[draft] 是编辑中的值，[savedName] 用来做顶栏标题
 * （打字时不跟着变，保存后才更新——与提供商详情同口径）。
 * [loaded] 为 false 时页面显示空；`notFound` = 该 id 已被删除/不存在。
 */
data class VoiceDetailUiState(
    val draft: VoiceProfile = VoiceProfile(id = ""),
    /** 已落库的名称（顶栏标题用；空则回退占位）。 */
    val savedName: String = "",
    val loaded: Boolean = false,
    /** 引用的配置已不存在（被外部删除 / 传入坏 id）。 */
    val notFound: Boolean = false,
) {
    val canSave: Boolean get() = draft.name.isNotBlank()
}
