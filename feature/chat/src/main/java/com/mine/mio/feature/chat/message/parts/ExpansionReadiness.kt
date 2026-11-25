package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.mio.feature.chat.message.presentation.reportRowResourceReady

// Only content present at the first expansion measure belongs to that click. Later model
// updates do not enroll more work or keep an already completed expansion alive.
internal class ExpansionReadiness {
    private var waiting by mutableIntStateOf(0)
    var acceptsInitialContent = true
        private set
    val ready: Boolean get() = waiting == 0

    fun seal() { acceptsInitialContent = false }

    fun register(ready: Boolean): (() -> Unit)? {
        if (!acceptsInitialContent || ready) return null
        waiting++
        var pending = true
        return {
            if (pending) {
                pending = false
                waiting--
            }
        }
    }
}

internal val LocalExpansionReadiness = compositionLocalOf<List<ExpansionReadiness>> { emptyList() }

// Completion, replacement and disposal all terminate this initial delivery. The same slot's
// subsequent loading state cannot reopen a resolved registration.
@Composable
internal fun ReportExpansionReady(identity: Any?, ready: Boolean) {
    reportRowResourceReady(identity, ready)
    val scopes = LocalExpansionReadiness.current
    // Ancestors can finish while a nested click is still waiting. Each owner keeps its own
    // registration: removing an ancestor must not release and recreate the child's lease.
    scopes.forEach { scope -> key(scope) {
        val registration = remember(scope, identity) { ExpansionRegistration(scope) }
        DisposableEffect(registration) {
            registration.start(ready)
            onDispose { registration.finish() }
        }
        SideEffect { if (ready) registration.finish() }
    } }
}

private class ExpansionRegistration(private val scope: ExpansionReadiness) {
    private var release: (() -> Unit)? = null
    fun start(ready: Boolean) { release = scope.register(ready) }
    fun finish() {
        release?.invoke()
        release = null
    }
}
