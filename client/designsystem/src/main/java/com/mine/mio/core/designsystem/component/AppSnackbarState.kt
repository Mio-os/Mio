package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

internal const val snackbarQueueLimit = 3

enum class AppSnackbarType(internal val durationMillis: Long) {
    Success(1_500),
    Error(5_000),
}

data class AppSnackbarNotice(val message: String, val type: AppSnackbarType)

@Stable
internal class AppSnackbarEntry(val notice: AppSnackbarNotice) {
    var revision by mutableIntStateOf(0)
        private set
    var detailOpen by mutableStateOf(false)
        internal set
    var dragging by mutableStateOf(false)
        internal set

    fun bumpRevision() {
        revision++
    }
}

@Stable
class AppSnackbarState {
    private val queue = mutableStateListOf<AppSnackbarEntry>()
    internal val current: AppSnackbarEntry? get() = queue.firstOrNull()
    internal val queuedCount: Int get() = queue.size

    fun show(message: String, type: AppSnackbarType) = show(AppSnackbarNotice(message, type))

    fun show(notice: AppSnackbarNotice) {
        val active = current
        if (active != null && active.notice == notice) {
            active.bumpRevision()
            return
        }
        // 轻提示（Success）在未看详情时直接被新提示顶替，避免连续操作排队拖沓；
        // Error 或正在查看详情时保留当前项，去重后入队等待。
        if (active != null && active.notice.type == AppSnackbarType.Success && !active.detailOpen) {
            queue[0] = AppSnackbarEntry(notice)
            return
        }
        if (queue.lastOrNull()?.notice == notice) return
        if (queue.size < snackbarQueueLimit) {
            queue.add(AppSnackbarEntry(notice))
        }
    }

    internal fun openDetail(entry: AppSnackbarEntry) {
        if (current === entry) entry.detailOpen = true
    }

    internal fun closeDetail(entry: AppSnackbarEntry, dismissEntry: Boolean = true) {
        entry.detailOpen = false
        if (dismissEntry && current === entry) queue.removeAt(0)
    }

    internal fun setDragging(entry: AppSnackbarEntry, dragging: Boolean) {
        if (current === entry) entry.dragging = dragging
    }

    internal fun dismiss(entry: AppSnackbarEntry) {
        if (current === entry) queue.removeAt(0)
    }
}

internal suspend fun runSnackbarCountdown(
    timeoutMillis: Long,
    paused: Flow<Boolean>,
    nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    onTimeout: () -> Unit,
) {
    var remaining = timeoutMillis
    paused.collectLatest { isPaused ->
        if (isPaused) return@collectLatest
        val startedAt = nowMillis()
        try {
            delay(remaining)
            onTimeout()
        } finally {
            remaining = (remaining - (nowMillis() - startedAt)).coerceAtLeast(0)
        }
    }
}

val LocalAppSnackbarState: ProvidableCompositionLocal<AppSnackbarState?> =
    staticCompositionLocalOf { null }

@Composable
fun rememberAppSnackbarState(): AppSnackbarState =
    LocalAppSnackbarState.current ?: remember { AppSnackbarState() }
