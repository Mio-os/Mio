package com.mine.minechat.feature.pets.runtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 追踪 MainActivity 前后台与离场时机，供桌宠双宿主平滑交接：
 * - onUserLeaveHint：用户主动上滑回桌面/切换应用时在窗口缩走前抢先交接给悬浮窗；
 * - 权限弹窗等半透明覆盖不触发 onUserLeaveHint 也不触发 onStop，应用内桌宠保持不误切。
 */
data class PetAppLifecycle(
    val started: Boolean = false,
    val windowFocused: Boolean = false,
    val leaving: Boolean = false,
) {
    val inForeground: Boolean get() = started && !leaving
}

class PetForegroundTracker {
    private val _state = MutableStateFlow(PetAppLifecycle())
    val state: StateFlow<PetAppLifecycle> = _state.asStateFlow()

    fun onStart() {
        _state.update { it.copy(started = true, leaving = false) }
    }

    fun onResume() {
        _state.update { it.copy(started = true, leaving = false) }
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        _state.update { it.copy(windowFocused = hasFocus) }
    }

    fun onUserLeaveHint() {
        _state.update { if (it.started) it.copy(leaving = true) else it }
    }

    fun onStop() {
        _state.update { it.copy(started = false, windowFocused = false, leaving = false) }
    }
}
