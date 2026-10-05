package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.chat.ChainPager
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.SessionTimeline

/**
 * 一个会话的驻留快照（2026-09-27 阶段 5 起：**一个键一个值**，替代原先「messages / versions 两张同帽表」）：
 *  - [messages] = 屏上驻留的**窗口**（自 [anchorId] 起至链尾；**不是整条链**，页界策略见 [ChainPager]）；
 *  - [versions] = 版本图（**全量**，与窗口无关：左右切版本要认出窗口内每条消息的同轮全部版本）；
 *  - [anchorId] = 窗口锚（窗口首条消息的 id；null = 窗口铺满全链）；
 *  - [paged] = 是否**已进入分页态**。
 *
 * ⚠ [paged] 不是冗余——「窗口铺满全链」有两种成因，必须分开（分页最容易做歪的一处）：
 *  - false = 链本来就一页装得下 ⇒ 链长过一页时**该开始分页**（否则长会话永远分不了页，分页白做）；
 *  - true 且 [anchorId] 为 null = 用户**已经一页页翻到链首** ⇒ 此后一次重载绝不能把窗口缩回链尾
 *    （缩回 = 他正读的第一条消息凭空消失；滚动恢复效应吃的是 `messageCount > 0`、不会重跑 ⇒ 画面直接跳到最新那页）。
 *
 * 派生规则全部集中在 [Companion]：**「缓存里存什么」是一条规则**，不分散到各写点各写一遍
 * （原先两张表就是靠「同写同读」的纪律维持同步，分页一加就成三份纪律 ⇒ 收成一处）。
 */
internal data class SessionCache(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val anchorId: String?,
    val paged: Boolean,
) {
    companion object {
        /**
         * 时间线 + 既有快照 → 新快照（切会话 / 重载共用）。锚在 id 上：链被编辑 / 重生成改写后，
         * 锚要么仍有效、要么**明确退化**为链尾一页（[ChainPager] 定，不猜、不吞全链）。
         */
        fun from(timeline: SessionTimeline, previous: SessionCache?): SessionCache =
            if (previous == null || !previous.paged) unpaged(timeline) else resumed(timeline, previous.anchorId)

        /** 锚上移一页后重建（`ChatSessionManager.loadOlder` 已算好新锚，此处只负责切片）。 */
        fun at(timeline: SessionTimeline, anchorId: String?): SessionCache =
            SessionCache(
                messages = ChainPager.resident(timeline.messages, anchorId),
                versions = timeline.versions,
                anchorId = anchorId,
                paged = true,
            )

        /** 未进入分页态：链长过一页才开始分页（一页装得下时 [ChainPager.resident] 原链原样返回，零重建）。 */
        private fun unpaged(timeline: SessionTimeline): SessionCache {
            val anchor = ChainPager.tailAnchor(timeline.messages)
            return SessionCache(
                messages = ChainPager.resident(timeline.messages, anchor),
                versions = timeline.versions,
                anchorId = anchor,
                paged = anchor != null,
            )
        }

        /** 已分页：沿用翻到的深度（[anchorId] 为 null = 已翻到链首 ⇒ 铺满保持铺满，绝不缩回链尾）。 */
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