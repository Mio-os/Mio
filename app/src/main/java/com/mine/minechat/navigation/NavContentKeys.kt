package com.mine.minechat.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.navigation.ChatRoute
import com.mine.minechat.feature.home.navigation.HomeRoute

/**
 * chat ↔ home 转场判定的键与载体分流（2026-10-23 自 AppNavHost.kt 拆出守 300 硬门；
 * 键定义 + pop 判定本是一组，挪进本文件后 AppNavHost 只留壳与接线）。
 *
 * nav3 的 `Scene.key` **不是路由实例**：`SinglePaneScene` 的 key 取自 `NavEntry.contentKey`，而
 * `entry<T>` DSL 给 contentKey 的缺省值 = 库内 `defaultContentKey(key)`。
 * ⚠ 2026-10-14 事故（nav3 1.1.5 → 1.2.0）：该公式被库换过——1.1.5 是 `key.toString()`，1.2.0 是
 * `"$key:${key::class}"`（Gradle 缓存两版 AAR 字节码对拍实锤）。旧代码按 1.1.5 公式手工模仿
 * `ChatRoute.toString()`，升级后比较恒 false，chat ↔ home **静默落回 [NavTransitions.Push] /
 * [NavTransitions.Pop] 左右滑动**（2026-09-22 同病灶第二回，那次是比较路由实例）。
 * **同源取法**：`defaultContentKey` 是 internal 不能直接调（编译器拦，已试）；但 [NavEntry] 的
 * contentKey 缺省参数在**库模块内**求值——空壳 NavEntry 一枚即可借库自己的缺省表达式拿到键，
 * 公式再改自动跟走（构造签名若变 = 编译期响亮报错，好过静默换样）。判定失效另有哨兵日志
 * （transitionSpec / [homePopTo] 的 else 分支），永不再无声。
 */
internal val ChatContentKey = NavEntry(key = ChatRoute, content = {}).contentKey
internal val HomeContentKey = NavEntry(key = HomeRoute, content = {}).contentKey

/**
 * 回聊天（home → chat）判定：命中则用镜像回放载体 [NavTransitions.HomePop]，否则普通 Pop。
 * pop 与手势预测返回（predictive back）共用——同一段转场两边必须完全一致，否则松手回弹会跳变。
 * 实测（2026-10-23 真机）：morph 进行中触发手势返回，nav3 seekable 转场把当前动画值快照为新转场
 * 起点——**从 80% 接续缩回**（ColorOS 同款中断续播），无需壳层自持进度线。
 */
internal fun AnimatedContentTransitionScope<Scene<NavKey>>.homePopTo(zoomPair: Boolean): ContentTransform =
    if (initialState.key == HomeContentKey && targetState.key == ChatContentKey) {
        NavTransitions.HomePop
    } else {
        // 哨兵（同 transitionSpec else 分支）：闸门说是缩放对却落回 Pop = 键公式又变了
        if (zoomPair) MineLog.w("AppNav", "缩放对判定失效(pop)：${targetState.key} ≠ ${ChatContentKey}（nav3 换 contentKey 公式？修 NavContentKeys 键定义）")
        NavTransitions.Pop
    }
