package com.mine.mio.feature.chat.message

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

// 触摸标志：任一指针在内容上按下 → touching=true，全部抬起 → false；供内层预览尾钉按下即冻结。
@Stable
internal class ListTouchFlag {
    var touching: Boolean by mutableStateOf(false)
        internal set
    var dragged: Boolean = false
        internal set
    var gestureSerial = 0
        internal set
}

// 纯被动触摸观察：Initial pass、零消费、不与任何手势打架，挂在 LazyColumn 上。
internal fun Modifier.trackListTouch(flag: ListTouchFlag): Modifier = pointerInput(flag) {
    try {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
            val startPos = down.position
            flag.gestureSerial++
            flag.touching = true
            flag.dragged = false
            ChatScrollProbe.ev("touch down")
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!flag.dragged && event.changes.any { (it.position - startPos).getDistanceSquared() > 4f }) {
                    flag.dragged = true
                }
                if (event.changes.none { it.pressed }) break
            }
            flag.touching = false
            flag.dragged = false
            ChatScrollProbe.ev("touch up")
        }
    } finally {
        // 修饰符移除时若还有指针按着，不能让 touching 永久粘住
        flag.touching = false
        flag.dragged = false
        ChatScrollProbe.ev("touch reset")
    }
}
