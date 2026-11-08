package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 跟随态：Following = 仍在原点（视觉底）附近，新消息/增长交程序钉底；Detached = 用户已把列表拉走，程序一律不碰。
internal enum class FollowMode { Following, Detached }

// 跟随态机：唯一回答「要不要跟随」的地方（反转布局下原点 = index 0）。
// 判据只看滚动位（首可见项 + 原点项内偏移），不量几何——内容变矮/底栏增减不会误判成用户离底。
@Stable
internal class FollowState(
    // 脱离带：原点项内偏移超过此值（或翻过原点项）= 用户把列表带走了
    private val detachBandPx: Float,
    // 复跟带：偏移小于此值才算真的回到原点（滞回，防边界抖动）
    private val attachBandPx: Float,
) {
    var mode: FollowMode by mutableStateOf(FollowMode.Following)
        private set

    val isFollowing: Boolean get() = mode == FollowMode.Following

    // 滚动位事件：index 0 = 原点项（视觉底）；带间保持现状（滞回）
    fun onScrollPosition(firstIndex: Int, offsetPx: Float) {
        when {
            firstIndex > 0 || offsetPx > detachBandPx -> mode = FollowMode.Detached
            firstIndex == 0 && offsetPx <= attachBandPx -> mode = FollowMode.Following
        }
    }

    // 显式回底（发送 / 回底 FAB）：用户要最新，立即复跟
    fun follow() {
        mode = FollowMode.Following
    }

    // 显式脱离（不自动回跟，恢复只靠用户回带/FAB/发送）：
    // ① 恢复到历史中段起步：初始即脱离，之后的增长不把读者拽回底；
    // ② 读位 = 离底意图（2026-11-09 用户拍板「点开在读、在读就别带我走」）：用户点开内容卡在读 ⇒ 立即脱离，
    //    与 follow()（发送/FAB = 回底意图）互为镜像
    fun startDetached() {
        mode = FollowMode.Detached
    }
}
