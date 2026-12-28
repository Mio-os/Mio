package com.mine.mio.feature.chat.message

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// 拖动抬手 → 惯性 fling 交接兜底宽限帧数：正常垂直甩手在同一帧/下帧由 onPreFling 立即接管并清除；
// 若子容器消费了拖动（如横向滑代码块）从未触发列表 onPreFling，宽限期结束后自动归零防永久卡死。
internal const val FlingHandoffGraceFrames = 2

// 触摸标志：任一指针在内容上按下 → touching=true，全部抬起 → false；
// 拖动抬手瞬间置起 pendingFlingHandoff，弥合 PointerEventPass.Initial UP 到 onPreFling 之间的 1 帧空窗。
@Stable
internal class ListTouchFlag {
    var touching: Boolean by mutableStateOf(false)
        internal set
    var dragged: Boolean = false
        internal set
    var pendingFlingHandoff: Boolean by mutableStateOf(false)
        internal set
    var gestureSerial = 0
        internal set
    private var handoffSerial = 0

    internal fun beginFlingHandoff(serial: Int) {
        handoffSerial = serial
        pendingFlingHandoff = true
    }

    internal fun endFlingHandoff(serial: Int) {
        if (handoffSerial == serial) {
            pendingFlingHandoff = false
        }
    }

    internal fun clearFlingHandoff() {
        pendingFlingHandoff = false
    }
}

// 纯被动触摸观察：Initial pass、零消费、不与任何手势打架，挂在 LazyColumn 上。
internal fun Modifier.trackListTouch(flag: ListTouchFlag): Modifier = pointerInput(flag) {
    coroutineScope {
        var handoffJob: Job? = null
        try {
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
                val startPos = down.position
                handoffJob?.cancel()
                handoffJob = null
                flag.gestureSerial++
                flag.clearFlingHandoff()
                flag.touching = true
                flag.dragged = false
                ChatScrollProbe.ev("touch down")
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (!flag.dragged && event.changes.any { it.id == down.id && (it.position - startPos).getDistanceSquared() > 4f }) {
                        flag.dragged = true
                    }
                    if (event.changes.none { it.pressed }) break
                }
                val wasDragged = flag.dragged
                val serial = flag.gestureSerial
                // 先置 handoff 再放 touching，保证同一快照内 touching || pendingFlingHandoff 绝不瞬断。
                if (wasDragged) {
                    flag.beginFlingHandoff(serial)
                }
                flag.touching = false
                flag.dragged = false
                if (wasDragged) {
                    handoffJob = launch {
                        repeat(FlingHandoffGraceFrames) { withFrameNanos {} }
                        flag.endFlingHandoff(serial)
                    }
                }
                ChatScrollProbe.ev("touch up")
            }
        } finally {
            // 修饰符移除时若还有指针按着，不能让 touching 或 handoff 永久粘住
            handoffJob?.cancel()
            flag.touching = false
            flag.dragged = false
            flag.clearFlingHandoff()
            ChatScrollProbe.ev("touch reset")
        }
    }
}
