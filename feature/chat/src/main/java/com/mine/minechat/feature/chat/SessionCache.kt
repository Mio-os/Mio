package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.chat.ChainPager
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.SessionTimeline

// 一个会话的驻留快照：messages = 自 anchorId 起至链尾的驻留窗口（页界策略见 ChainPager，不是整条链）；
// versions = 全量版本图；anchorId = 窗口锚（null = 铺满全链）；paged = 是否已进入分页态（区分「链本来就
// 一页装得下」与「已翻到链首」两种成因，已翻到链首后重载绝不缩回链尾）。派生规则全部集中在 Companion。
internal data class SessionCache(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val anchorId: String?,
    val paged: Boolean,
) {
    companion object {
        // 时间线 + 既有快照 → 新快照（切会话/重载共用）：锚在 id 上，链被编辑/重生成改写后
        // 锚要么仍有效、要么明确退化为链尾一页（ChainPager 定，不猜、不吞全链）。
        fun from(timeline: SessionTimeline, previous: SessionCache?): SessionCache =
            if (previous == null || !previous.paged) unpaged(timeline) else resumed(timeline, previous.anchorId)

        // 锚上移一页后重建（loadOlder 已算好新锚，此处只负责切片）。
        fun at(timeline: SessionTimeline, anchorId: String?): SessionCache =
            SessionCache(
                messages = ChainPager.resident(timeline.messages, anchorId),
                versions = timeline.versions,
                anchorId = anchorId,
                paged = true,
            )

        // 未进入分页态：链长过一页才开始分页（一页装得下时原链原样返回，零重建）。
        private fun unpaged(timeline: SessionTimeline): SessionCache {
            val anchor = ChainPager.tailAnchor(timeline.messages)
            return SessionCache(
                messages = ChainPager.resident(timeline.messages, anchor),
                versions = timeline.versions,
                anchorId = anchor,
                paged = anchor != null,
            )
        }

        // 已分页：沿用翻到的深度（anchorId 为 null = 已翻到链首 ⇒ 铺满保持铺满，绝不缩回链尾）。
        private fun resumed(timeline: SessionTimeline, anchorId: String?): SessionCache {
            val anchor = ChainPager.normalizedAnchor(timeline.messages, anchorId)
            return SessionCache(
                messages = ChainPager.resident(timeline.messages, anchor),
                versions = timeline.versions,
                anchorId = anchor,
                paged = true,
            )
        }
    }
}