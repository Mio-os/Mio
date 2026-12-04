package com.mine.mio.core.contentui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One serial preparer and one readable commit slot; appends never cancel a compilation in flight. */
class ContentSession<T>(
    scope: CoroutineScope,
    private val compiler: ContentCompiler<T>,
    private val dispatcher: CoroutineDispatcher = ContentPreparationDispatcher,
) : AutoCloseable {
    private val updates = Channel<Unit>(Channel.CONFLATED)
    private val mutableState = MutableStateFlow(ContentState<T>())
    val state: StateFlow<ContentState<T>> = mutableState.asStateFlow()
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val worker: Job = scope.launch {
        for (signal in updates) {
            val request = mutableState.value.requested ?: continue
            if (!isCurrentChain(request)) continue
            if (mutableState.value.committed?.request == request) continue
            try {
                val prepared = withContext(dispatcher) { compiler.prepare(request) }
                commit(request, prepared)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                reportFailure(request, failure)
            }
        }
    }

    /** Returns the existing request for identical input; large strings never enter SavedState. */
    fun update(input: ContentInput): ContentRequest {
        check(!closed.get()) { "Content session is closed" }
        val request: ContentRequest
        while (true) {
            val current = mutableState.value
            val previous = current.requested
            if (previous?.input == input) return previous
            val epoch = (previous?.epoch ?: 0L) + if (previous == null || !continues(previous.input, input)) 1L else 0L
            val next = ContentRequest(input, epoch, (previous?.revision ?: 0L) + 1L)
            val readable = current.committed.takeIf { it?.request?.input?.documentKey == input.documentKey }
            if (mutableState.compareAndSet(current, ContentState(requested = next, committed = readable))) {
                request = next
                break
            }
        }
        try {
            val cached = compiler.cached(request)
            if (cached != null) commit(request, cached)
            else if (updates.trySend(Unit).isFailure) check(closed.get()) { "Content update channel rejected a live request" }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            reportFailure(request, failure)
        }
        return request
    }

    private fun continues(previous: ContentInput, next: ContentInput): Boolean =
        continuesContentInput(previous, next)

    private fun isCurrentChain(request: ContentRequest): Boolean =
        !closed.get() && request.epoch == mutableState.value.requested?.epoch

    // StateFlow resumes collectors after its own CAS. No external monitor may surround that notification.
    private fun commit(request: ContentRequest, value: T) {
        while (!closed.get()) {
            val current = mutableState.value
            val latest = current.requested ?: return
            if (request.epoch != latest.epoch || request.revision <= (current.committed?.request?.revision ?: 0L)) return
            // Within the same epoch, update() already proved transitive monotonic appends at every revision step.
            if (request.revision > latest.revision || request.input.text.length > latest.input.text.length) return
            if (mutableState.compareAndSet(current, current.copy(committed = PreparedContent(request, value)))) return
        }
    }

    private fun reportFailure(request: ContentRequest, failure: Exception) {
        while (!closed.get()) {
            val current = mutableState.value
            if (current.requested != request) return
            if (mutableState.compareAndSet(current, current.copy(failure = ContentFailure(request, failure)))) return
        }
    }

    override fun close() {
        if (closed.getAndSet(true)) return
        updates.close()
        worker.cancel()
    }
}

internal fun continuesContentInput(previous: ContentInput, next: ContentInput): Boolean =
    previous.documentKey == next.documentKey && previous.configurationKey == next.configurationKey &&
        (!previous.sourceFinished || next == previous) &&
        (next.isProvenAppendOf(previous) || next.text === previous.text || next.text.startsWith(previous.text))
