package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 跟随态：Following = 末条底边仍在锚线跟随带内，涨幅交程序钉底；Detached = 用户已把列表拉走/点开在读，程序一律不碰。
internal enum class FollowMode { Following, Detached }

// 跟随态机：唯一回答「要不要跟随」的地方（正向布局，锚线 = 视口底 − 底 contentPadding）。
// 判据 = 末条底边探出锚线的距离（overhang：>0 离底多少、<0 内容不满一屏），带滞回；
// 谁把 overhang 挪走的（用户滚动 / 内容增长）归调用方分辨——跟随中的增长由钉底效应先补平、不进本机（增长不误判离底）。
@Stable
internal class FollowState(
    // 脱离带：末条底边探出锚线超过此值 = 用户把列表带走了
    private val detachBandPx: Float,
    // 复跟带：探出小于此值才算真的回到带内（滞回，防边界抖动）
    private val attachBandPx: Float,
) {
    var mode: FollowMode by mutableStateOf(FollowMode.Following)
        private set

    val isFollowing: Boolean get() = mode == FollowMode.Following

    private val expansions = mutableSetOf<Expansion>()
    private var projectedOverhangPx = 0f
    private var detachedForExpansion = false

    var isExpanding by mutableStateOf(false)
        private set

    fun beginExpansion(overhangPx: Float, currentHeightPx: Int): Expansion? {
        if (!isFollowing || !overhangPx.isFinite()) return null
        if (expansions.isEmpty()) projectedOverhangPx = overhangPx
        return Expansion(currentHeightPx).also {
            expansions.add(it)
            isExpanding = true
        }
    }

    internal inner class Expansion(private val initialHeightPx: Int) {
        private var targetHeightPx: Int? = null
        val isActive: Boolean get() = this in expansions

        // Measure the destination once, before the reveal reports its animated height to the list.
        fun measure(open: Boolean, fullHeightPx: Int, heightPx: Int) {
            if (!isActive) return
            if (open && targetHeightPx == null) {
                targetHeightPx = fullHeightPx
                projectedOverhangPx += fullHeightPx - initialHeightPx
                if (isFollowing && projectedOverhangPx > detachBandPx) {
                    detachedForExpansion = true
                    set(FollowMode.Detached, projectedOverhangPx)
                }
            }
            if (heightPx == if (open) fullHeightPx else 0) finish(heightPx)
        }

        fun finish(heightPx: Int) {
            if (!expansions.remove(this)) return
            projectedOverhangPx += heightPx - (targetHeightPx ?: initialHeightPx)
            isExpanding = expansions.isNotEmpty()
        }
    }

    // 位置事件：overhang = 末条底边探出锚线多少 px（>0 离底，<0 不满一屏）
    var visibleWriters = 0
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

    fun onOverhang(overhangPx: Float, fromUserScroll: Boolean = false) {
        if (holdingRead && !fromUserScroll) return
        if (fromUserScroll) {
            finishHomeCatchUp()
            if (overhangPx <= attachBandPx) holdingRead = false
        }
        when {
            overhangPx > detachBandPx -> set(FollowMode.Detached, overhangPx)
            overhangPx <= attachBandPx && (!detachedForExpansion || fromUserScroll) -> {
                detachedForExpansion = false
                set(FollowMode.Following, overhangPx)
            }
        }
    }

    // 显式回底（发送 / 回底 FAB）：用户要最新，立即复跟
    fun follow() {
        finishHomeCatchUp()
        resumeFollowing()
    }

    private fun resumeFollowing() {
        holdingRead = false
        returningFollower = false
        expansions.clear()
        isExpanding = false
        detachedForExpansion = false
        set(FollowMode.Following, Float.NaN)
    }

    // 显式脱离（不自动回跟，恢复只靠用户回带/FAB/发送）：
    // ① 恢复到历史中段起步：初始即脱离，之后的增长不把读者拽回底；
    // ② 读位 = 离底意图（2026-11-09 用户拍板「点开在读、在读就别带我走」）：用户点开内容卡在读 ⇒ 立即脱离，
    //    与 follow()（发送/FAB = 回底意图）互为镜像
    fun startDetached() = set(FollowMode.Detached, Float.NaN)

    // 原语义保留：态不变也照写（快照同值写不失效）；取证只在真翻转时记一行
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
