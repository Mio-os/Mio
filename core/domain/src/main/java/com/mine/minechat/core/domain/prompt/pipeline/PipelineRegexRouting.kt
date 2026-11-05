package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript

// ST 语义正则调度路由：按消息类型路由（USER_INPUT 只跑 user、AI_OUTPUT 只跑 assistant、
// WORLD_INFO 只跑世界书条目），系统块/扩展/prefill 零聊天正则；深度窗口闭区间（prompt 语境最新 = 1）。
internal object PipelineRegexRouting {

    // 聊天消息槽位名（PresetExpander 展开与裸卡回退同此命名）。
    private const val CHAT_USER_SLOT = "chatHistory·user"
    private const val CHAT_ASSISTANT_SLOT = "chatHistory·assistant"

    // 消息槽位 → 聊天正则位置：user/assistant 聊天行映射对应位置，其余槽位返回 null 不跑聊天正则。
    fun chatPlacementOf(slot: String): RegexPlacement? = when (slot) {
        CHAT_USER_SLOT -> RegexPlacement.USER_INPUT
        CHAT_ASSISTANT_SLOT -> RegexPlacement.AI_OUTPUT
        else -> null
    }

    // prompt 语境可见性：纯显示皮肤（markdownOnly 且非 promptOnly）不进 prompt 通道。
    fun promptVisible(s: RegexScript): Boolean = !(s.markdownOnly && !s.promptOnly)

    // 显示语境可见性：纯 prompt 修饰（promptOnly 且非 markdownOnly）不进显示通道。
    fun displayVisible(s: RegexScript): Boolean = !(s.promptOnly && !s.markdownOnly)

    // 脚本对某条 chat 消息是否生效；[depth] 距最新聊天消息数（最新 = 1）。
    // 判定序 = disabled → placement ∋ kind → 配置白名单（空不过滤）→ 四象限 → 深度区间 → onlyNames（空不过滤）。
    fun applies(s: RegexScript, kind: RegexPlacement, depth: Int, config: PipelineConfig): Boolean {
        if (s.disabled) return false
        if (kind !in s.placement) return false
        if (config.regexPlacements.isNotEmpty() && kind !in config.regexPlacements) return false
        if (!promptVisible(s)) return false
        if (!inDepthWindow(s, depth)) return false
        if (config.regexOnlyNames.isNotEmpty() && s.name !in config.regexOnlyNames) return false
        return true
    }

    // 显示语境判定（[applies] 的显示侧对应，无配置参数）；[depth] 距最新消息数（最新 = 0，与 prompt 语境不同）。
    // 判定序 = disabled → placement ∋ kind → 显示四象限 → 深度闭区间。
    fun displayApplies(s: RegexScript, kind: RegexPlacement, depth: Int): Boolean {
        if (s.disabled) return false
        if (kind !in s.placement) return false
        if (!displayVisible(s)) return false
        return inDepthWindow(s, depth)
    }

    // 深度窗口闭区间判定：minDepth/maxDepth 为 null 或 -1（ST「未设」）时等价不限深。
    private fun inDepthWindow(s: RegexScript, depth: Int): Boolean {
        val min = s.minDepth
        if (min != null && min >= -1 && depth < min) return false
        val max = s.maxDepth
        if (max != null && max >= 0 && depth > max) return false
        return true
    }
}
