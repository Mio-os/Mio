package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 读位计数（2026-11-05 重构后仅剩这一个职责）：**用户展开了某个内容卡**。
 *
 * 历史上读位电平是跟随系统的核心闸门（展开即停火、读毕补钉等），随指令机器一并退役——
 * 跟随判定已改为**无状态几何**（`isAtBottom`，见 [MessageListScrollEffects]），展开把底边
 * 推出带宽 ⇒ 天然不钉底，收起回来 ⇒ 天然复跟，不需要任何电平参与。
 *
 * 唯一保留的消费者 = **完成折盒延后**（D2）：生成结束那一拍若用户还在展开态读内容，
 * 折盒推迟到他收起为止——这个产品语义与滚动无关，故读位计数独立存活。
 */
@Stable
internal class ReadingState {
    /** 展开中的组件持有的 token 集合；非空 = 有人在读。 */
    var tokens: Set<Any> by mutableStateOf(emptySet())
        private set

    val isReading: Boolean get() = tokens.isNotEmpty()

    fun add(token: Any) {
        tokens = tokens + token
    }

    fun remove(token: Any) {
        tokens = tokens - token
    }

    fun clear() {
        tokens = emptySet()
    }
}
