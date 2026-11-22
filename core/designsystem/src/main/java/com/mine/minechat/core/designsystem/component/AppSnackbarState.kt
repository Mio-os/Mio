package com.mine.minechat.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

internal const val snackbarStackLimit = 3

enum class AppSnackbarType(internal val durationMillis: Long) {
    Success(1_500),
    Error(5_000),
}

data class AppSnackbarNotice(val message: String, val type: AppSnackbarType)

@Stable
internal class AppSnackbarEntry(val notice: AppSnackbarNotice) {
    var expanded by mutableStateOf(false)
        private set

    fun toggleExpanded() {
        expanded = !expanded
    }
}

@Stable
class AppSnackbarState {
    private val queue = mutableStateListOf<AppSnackbarEntry>()
    internal val current: AppSnackbarEntry? get() = queue.firstOrNull()

    internal fun layerAt(depth: Int): AppSnackbarEntry? =
        if (depth in 0 until snackbarStackLimit) queue.getOrNull(depth) else null

    fun show(message: String, type: AppSnackbarType) = show(AppSnackbarNotice(message, type))

    fun show(notice: AppSnackbarNotice) {
        queue.add(AppSnackbarEntry(notice))
    }

    internal fun toggleExpanded(entry: AppSnackbarEntry) {
        if (current === entry) entry.toggleExpanded()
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
