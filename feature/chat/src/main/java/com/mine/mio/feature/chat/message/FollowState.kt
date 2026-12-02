package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 跟随是用户意图，内容产生的暂时离底不能改写它。
internal enum class FollowMode { Following, Detached }

// 唯一跟随状态机（拍平旧 FollowMode × ReadPhase，杜绝非法组合）。
internal sealed interface FollowStatus {
    /** 正常跟随尾部；homeCatchUp 为 true 表示从 Home 复跟后尚未收到新实时源 */
    data class Following(val homeCatchUp: Boolean = false) : FollowStatus

    /** 因手动展开超出视口而暂停跟随（未发生手动滑离）；折叠完成后可恢复 Following */
    data object PausedByExpansion : FollowStatus

    /** 脱离跟随；explicit 为 true 表示显式读位（阅读/选中/Home 离底恢复），布局收缩不自动恢复 */
    data class Detached(val explicit: Boolean = false) : FollowStatus

    /** 从 Home 返回，等待首帧真实几何裁决 */
    data object RestoringHome : FollowStatus
}

// 外层真实滚动、手动展开/折叠和显式读位分别进入；布局只允许在带内恢复，永不因增长脱跟。
@Stable
internal class FollowState(
    // 用户滑离或手动展开的脱离带；自动布局增长不使用它取消跟随。
    private val detachBandPx: Float,
    // 复跟带：探出小于此值才算回到带内（滞回防边界抖动）
    private val attachBandPx: Float,
) {
    var status: FollowStatus by mutableStateOf(FollowStatus.Following())
        private set

    val isFollowing: Boolean get() = status is FollowStatus.Following

    val mode: FollowMode get() = if (isFollowing) FollowMode.Following else FollowMode.Detached

    // 恢复阶段可观察：单独解除保护也会唤醒等待执行的滚动。
    val protectsHomeRead: Boolean
        get() = status is FollowStatus.RestoringHome || (status as? FollowStatus.Following)?.homeCatchUp == true

    fun restoreRead(wasFollowing: Boolean) {
        val target = if (wasFollowing) FollowStatus.RestoringHome else FollowStatus.Detached(explicit = true)
        set(target, Float.NaN, "home")
    }

    fun resolveReturn(overhang: Float): Boolean {
        if (status != FollowStatus.RestoringHome) return false
        if (overhang <= detachBandPx) {
            set(FollowStatus.Following(homeCatchUp = true), overhang, "homeReturn")
        } else {
            set(FollowStatus.Detached(explicit = true), overhang, "home")
        }
        return true
    }

    fun holdRead(reason: String = "home") {
        set(FollowStatus.Detached(explicit = true), Float.NaN, reason)
    }

    fun finishHomeCatchUp() {
        when (val current = status) {
            is FollowStatus.Following -> if (current.homeCatchUp) status = FollowStatus.Following(homeCatchUp = false)
            FollowStatus.RestoringHome -> set(FollowStatus.Detached(explicit = false), Float.NaN, "homeEnd")
            else -> Unit
        }
    }

    fun onLayout(overhangPx: Float) {
        // 布局自身收缩（非显式读位、非 Home 待裁决）在末项底边已回到锚线以内（<= 0.5px）时静默复跟；
        // 不得在 overhang 仍为正的 attachBand 内提前复跟，否则收起中途触发 scrollBy(+overhang) 形成跳动。
        val canAutoReattach = status is FollowStatus.PausedByExpansion ||
            (status as? FollowStatus.Detached)?.explicit == false
        if (canAutoReattach && overhangPx <= 0.5f) {
            set(FollowStatus.Following(), overhangPx)
        }
    }

    fun onUserScroll(overhangPx: Float, away: Boolean) {
        finishHomeCatchUp()
        if (overhangPx <= attachBandPx) {
            set(FollowStatus.Following(), overhangPx)
        } else if (away && overhangPx > detachBandPx) {
            // 用户主动滑离后升级为 Detached，后续折叠不再抢回读位
            set(FollowStatus.Detached(explicit = false), overhangPx, "user")
        }
    }

    fun onExpansion(overhangPx: Float) {
        finishHomeCatchUp()
        if (isFollowing && overhangPx > detachBandPx) {
            set(FollowStatus.PausedByExpansion, overhangPx, "expansion")
        }
    }

    // 与 onExpansion 对称：折叠完成且期间未发生用户滑离时，恢复自动跟随。
    fun onCollapse() {
        if (status == FollowStatus.PausedByExpansion) {
            set(FollowStatus.Following(), Float.NaN, "collapse")
        }
    }

    // 显式回底（发送 / 回底 FAB）：立即复跟
    fun follow() {
        set(FollowStatus.Following(), Float.NaN, "follow")
    }

    // 显式脱离（恢复历史中段或非折叠类阅读入口）
    fun startDetached(reason: String = "history") {
        set(FollowStatus.Detached(explicit = false), Float.NaN, reason)
    }

    // 态不变也照写（快照同值写不失效）；取证只在可见模式真翻转时记一行
    private fun set(target: FollowStatus, overhangPx: Float, reason: String = "position") {
        val prevMode = mode
        status = target
        val nextMode = mode
        if (prevMode == nextMode) return
        ChatScrollProbe.ev("mode") {
            val change = "${prevMode.name}→${nextMode.name}"
            if (overhangPx.isNaN()) "$change reason=$reason" else "$change reason=$reason ov=${overhangPx.toInt()}"
        }
    }
}
