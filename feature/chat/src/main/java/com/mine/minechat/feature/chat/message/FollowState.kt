package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 跟随态：Following = 底边仍在跟随带内，涨幅交程序钉底；Detached = 用户已把列表拉走，程序一律不碰。
internal enum class FollowMode { Following, Detached }

// 跟随态机：唯一回答「要不要跟随」的地方；几何只在这里做判据，不再当每帧触发源（谁把列表挪走的判别归调用方）。
@Stable
internal class FollowState(
    // 脱离带：末条底边离锚线超过此值 = 用户把列表带走了
    private val detachBandPx: Float,
    // 复跟带：小于此值才算真的回到带内（滞回，防边界抖动）
    private val attachBandPx: Float,
) {
    var mode: FollowMode by mutableStateOf(FollowMode.Following)
        private set

    val isFollowing: Boolean get() = FollowMode.Following == mode

    // 几何事件：overhang = 末条底边探出锚线多少 px（>0 离底，<0 内容不满一屏）
    fun onGeometry(overhangPx: Float) {
        when {
            overhangPx > detachBandPx -> mode = FollowMode.Detached
            overhangPx <= attachBandPx -> mode = FollowMode.Following
        }
    }

    // 显式回底（发送 / 回底 FAB）：用户要最新，立即复跟
    fun follow() {
        mode = FollowMode.Following
    }

    // 恢复到历史中段起步：初始即脱离，之后的涨幅不把读者拽回底
    fun startDetached() {
        mode = FollowMode.Detached
    }
}