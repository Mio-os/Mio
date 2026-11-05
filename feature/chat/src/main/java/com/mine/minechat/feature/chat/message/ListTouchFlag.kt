package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * 触摸标志：任一指针在内容上按下 → touching=true，全部抬起 → false。
 *
 * 2026-11-05 重构后唯一消费者 = 内层思考预览的尾钉（按下即冻结，不等 touchSlop）；
 * 外层列表跟随已改无状态几何（isAtBottom），不再需要它。
 */
@Stable
internal class ListTouchFlag {
    var touching: Boolean by mutableStateOf(false)
        internal set
}

/** 纯被动触摸观察：Initial pass、零消费、不与列表滚动/气泡点击/横滑版本任何手势打架。挂在 LazyColumn 上。 */
internal fun Modifier.trackListTouch(flag: ListTouchFlag): Modifier = pointerInput(flag) {
    try {
        awaitEachGesture {
            awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
            flag.touching = true
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.none { it.pressed }) break
            }
            flag.touching = false
        }
    } finally {
        // 修饰符被移除/组件销毁时若还有指针按着，不能让 touching 永久粘住（内层预览展开/完成折叠会换内容）
        flag.touching = false
    }
}
