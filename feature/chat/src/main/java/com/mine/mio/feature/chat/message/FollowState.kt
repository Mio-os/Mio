package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 跟随是用户意图，内容产生的暂时离底不能改写它。
internal enum class FollowMode { Following, Detached }

// 极简两态跟随状态机：Following（跟底）与 Detached（阅读/暂停跟底）。
internal sealed interface FollowStatus {
    /** 正常跟随尾部 */
    data object Following : FollowStatus

    /** 脱离跟随；explicit 为 true 表示显式读位（选字/阅读），布局收缩不自动恢复；
     *  awaitingGrowth 为 true 表示刚点击手动展开、卡片尚未撑开超出视口，避免首帧 overhang<=0.5px 提前复跟。 */
    data class Detached(val explicit: Boolean = false, val awaitingGrowth: Boolean = false) : FollowStatus
}

@Stable
internal class FollowState(
    // 用户滑离的脱离带；自动布局增长不使用它取消跟随。
    private val detachBandPx: Float,
    // 复跟带：探出小于此值才算回到带内（滞回防边界抖动）
    private val attachBandPx: Float,
) {
    var status: FollowStatus by mutableStateOf(FollowStatus.Following)
        private set

    val isFollowing: Boolean get() = status === FollowStatus.Following

    val mode: FollowMode get() = if (isFollowing) FollowMode.Following else FollowMode.Detached

    fun holdRead(reason: String = "reading") {
        set(FollowStatus.Detached(explicit = true), Float.NaN, reason)
    }

    fun onLayout(overhangPx: Float) {
        val detached = status as? FollowStatus.Detached ?: return
        if (detached.explicit) return
        if (detached.awaitingGrowth) {
            if (overhangPx > 0.5f) status = FollowStatus.Detached(explicit = false, awaitingGrowth = false)
            return
        }
        // 布局收缩（非显式读位）且末项底边已回到锚线以内（<= 0.5px）时静默复跟，不触发向下补滚。
        if (overhangPx <= 0.5f) {
            set(FollowStatus.Following, overhangPx)
        }
    }

    fun onUserScroll(overhangPx: Float, away: Boolean) {
        if (overhangPx <= attachBandPx) {
            set(FollowStatus.Following, overhangPx)
        } else if (away && overhangPx > detachBandPx) {
            set(FollowStatus.Detached(explicit = false), overhangPx, "user")
        }
    }

    // 显式回底（发送 / 回底 FAB）：立即复跟
    fun follow() {
        set(FollowStatus.Following, Float.NaN, "follow")
    }

    // 手动展开思考/工具卡片暂停跟底：等卡片撑高后再允许收起自然复跟，避免点击首帧立刻被 onLayout(0) 复跟。
    fun pauseForExpansion() {
        if (isFollowing) set(FollowStatus.Detached(explicit = false, awaitingGrowth = true), Float.NaN, "expansion")
    }

    // 脱离跟底（恢复历史中段 / 关闭自动滚动）
    fun startDetached(reason: String = "history") {
        set(FollowStatus.Detached(explicit = false), Float.NaN, reason)
    }

    private fun set(target: FollowStatus, overhangPx: Float, reason: String = "position") {
        val prevMode = mode
        status = target
        val nextMode = mode
        if (prevMode != nextMode) {
            val tag = if (nextMode == FollowMode.Following) "FOLLOW" else "DETACH"
            ChatScrollProbe.ev("mode→$tag") { "ov=${if (overhangPx.isFinite()) overhangPx.toInt() else -1} $reason" }
        }
    }
}
