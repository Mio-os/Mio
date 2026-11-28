package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 跟随是用户意图，内容产生的暂时离底不能改写它。
internal enum class FollowMode { Following, Detached }

private enum class ReadPhase { None, RestoringFollower, HomeCatchUp, Holding }

// 外层真实滚动、手动展开测量和显式读位分别进入；布局只允许在带内恢复，永不因增长脱跟。
@Stable
internal class FollowState(
    // 用户滑离或手动展开的脱离带；自动布局增长不使用它取消跟随。
    private val detachBandPx: Float,
    // 复跟带：探出小于此值才算回到带内（滞回防边界抖动）
    private val attachBandPx: Float,
) {
    var mode: FollowMode by mutableStateOf(FollowMode.Following)
        private set

    val isFollowing: Boolean get() = mode == FollowMode.Following

    private var readPhase by mutableStateOf(ReadPhase.None)

    // 恢复阶段可观察：单独解除保护也会唤醒等待执行的滚动。
    val protectsHomeRead: Boolean get() = readPhase == ReadPhase.RestoringFollower || readPhase == ReadPhase.HomeCatchUp

    fun restoreRead(wasFollowing: Boolean) {
        startDetached()
        readPhase = if (wasFollowing) ReadPhase.RestoringFollower else ReadPhase.Holding
    }

    fun resolveReturn(overhang: Float): Boolean {
        if (readPhase != ReadPhase.RestoringFollower) return false
        if (overhang <= detachBandPx) {
            readPhase = ReadPhase.HomeCatchUp
            set(FollowMode.Following, overhang)
        } else holdRead()
        return true
    }

    fun holdRead(reason: String = "home") {
        readPhase = ReadPhase.Holding
        startDetached(reason)
    }

    fun finishHomeCatchUp() {
        if (protectsHomeRead) readPhase = ReadPhase.None
    }

    fun onLayout(overhangPx: Float) {
        // 布局自身收缩（如折叠行收回）只能在末项底边已回到锚线以内（<= 0.5px，maintainTail 不再补滚）时静默复跟；
        // 不得在 overhang 仍为正的 attachBand 内提前复跟，否则收起中途触发 scrollBy(+overhang) 再被短列表钳回 0，形成收尾跳动。
        if (readPhase != ReadPhase.Holding && readPhase != ReadPhase.RestoringFollower && overhangPx <= 0.5f) {
            set(FollowMode.Following, overhangPx)
        }
    }

    fun onUserScroll(overhangPx: Float, away: Boolean) {
        finishHomeCatchUp()
        if (overhangPx <= attachBandPx) {
            readPhase = ReadPhase.None
            set(FollowMode.Following, overhangPx)
        } else if (away && overhangPx > detachBandPx) {
            set(FollowMode.Detached, overhangPx, "user")
        }
    }

    fun onExpansion(overhangPx: Float) {
        finishHomeCatchUp()
        if (isFollowing && overhangPx > detachBandPx) set(FollowMode.Detached, overhangPx, "expansion")
    }

    // 显式回底（发送 / 回底 FAB）：立即复跟
    fun follow() {
        finishHomeCatchUp()
        resumeFollowing()
    }

    private fun resumeFollowing() {
        readPhase = ReadPhase.None
        set(FollowMode.Following, Float.NaN)
    }

    // 显式脱离（恢复历史中段或非折叠类阅读入口）
    fun startDetached(reason: String = "history") = set(FollowMode.Detached, Float.NaN, reason)

    // 态不变也照写（快照同值写不失效）；取证只在真翻转时记一行
    private fun set(target: FollowMode, overhangPx: Float, reason: String = "position") {
        val prev = mode
        mode = target
        if (prev == target) return
        ChatScrollProbe.ev("mode") {
            val change = "${prev.name}→${target.name}"
            if (overhangPx.isNaN()) "$change reason=$reason" else "$change reason=$reason ov=${overhangPx.toInt()}"
        }
    }
}
