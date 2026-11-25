package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 跟随态：Following = 末条底边仍在锚线跟随带内；Detached = 用户拉离底或展开超出一屏，自动追底停手。
internal enum class FollowMode { Following, Detached }

// 跟随态机（正向布局，锚线 = 视口底 − 底 contentPadding）：
// 严格两态 + 滞回（detachBand / attachBand）；手动展开/收起卡片不再走预测锁，
// 由外层白名单（仅流式生成 / 键盘上顶 / 新消息追加）决定何时允许主动钉底。
@Stable
internal class FollowState(
    // 脱离带：末条底边探出锚线超过此值 = 离开底部
    private val detachBandPx: Float,
    // 复跟带：探出小于此值才算回到带内（滞回防边界抖动）
    private val attachBandPx: Float,
) {
    var mode: FollowMode by mutableStateOf(FollowMode.Following)
        private set

    val isFollowing: Boolean get() = mode == FollowMode.Following

    var visibleWriters: Int by mutableIntStateOf(0)
        internal set
    private var returningFollower = false
    private var holdingRead = false

    // 首帧仍在跟随带内时允许继续跟随，同时保护迟到的回程内容。
    var protectsHomeRead = false
        private set

    fun restoreRead(wasFollowing: Boolean) {
        startDetached()
        returningFollower = wasFollowing
        holdingRead = !wasFollowing
        protectsHomeRead = wasFollowing
    }

    fun resolveReturn(overhang: Float): Boolean {
        if (!returningFollower) return false
        returningFollower = false
        if (overhang <= detachBandPx) resumeFollowing() else holdRead()
        return true
    }

    fun holdRead() {
        holdingRead = true
        protectsHomeRead = false
        startDetached()
    }

    fun finishHomeCatchUp() { protectsHomeRead = false }

    // 位置事件：overhang = 末条底边探出锚线多少 px（>0 离底，<0 不满一屏）
    fun onOverhang(overhangPx: Float, fromUserScroll: Boolean = false) {
        if (holdingRead && !fromUserScroll) return
        if (fromUserScroll) {
            finishHomeCatchUp()
            if (overhangPx <= attachBandPx) holdingRead = false
        }
        when {
            overhangPx > detachBandPx -> set(FollowMode.Detached, overhangPx)
            overhangPx <= attachBandPx -> set(FollowMode.Following, overhangPx)
        }
    }

    // 显式回底（发送 / 回底 FAB）：立即复跟
    fun follow() {
        finishHomeCatchUp()
        resumeFollowing()
    }

    private fun resumeFollowing() {
        holdingRead = false
        returningFollower = false
        set(FollowMode.Following, Float.NaN)
    }

    // 显式脱离（恢复历史中段或非折叠类阅读入口）
    fun startDetached() = set(FollowMode.Detached, Float.NaN)

    // 态不变也照写（快照同值写不失效）；取证只在真翻转时记一行
    private fun set(target: FollowMode, overhangPx: Float) {
        val prev = mode
        mode = target
        if (prev == target) return
        ChatScrollProbe.ev("mode") {
            val change = "${prev.name}→${target.name}"
            if (overhangPx.isNaN()) change else "$change ov=${overhangPx.toInt()}"
        }
    }
}
