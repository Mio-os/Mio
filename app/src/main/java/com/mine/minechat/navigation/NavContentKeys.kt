package com.mine.minechat.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.navigation.ChatRoute
import com.mine.minechat.feature.home.navigation.HomeRoute

// chat ↔ home 转场判定的键与载体分流：contentKey 借空壳 NavEntry 的库缺省表达式同源取值，
// 库改公式自动跟走；判定失效有哨兵日志（transitionSpec / homePopTo 的 else 分支）
internal val ChatContentKey = NavEntry(key = ChatRoute, content = {}).contentKey
internal val HomeContentKey = NavEntry(key = HomeRoute, content = {}).contentKey

// 回聊天（home → chat）判定：命中用镜像回放载体 HomePop，否则普通 Pop；pop 与预测返回共用同一判定
internal fun AnimatedContentTransitionScope<Scene<NavKey>>.homePopTo(zoomPair: Boolean): ContentTransform =
    if (initialState.key == HomeContentKey && targetState.key == ChatContentKey) {
        NavTransitions.HomePop
    } else {
        // 哨兵（同 transitionSpec else 分支）：闸门说是缩放对却落回 Pop = 键公式又变了
        if (zoomPair) MineLog.w("AppNav", "缩放对判定失效(pop)：${targetState.key} ≠ ${ChatContentKey}（nav3 换 contentKey 公式？修 NavContentKeys 键定义）")
        NavTransitions.Pop
    }
