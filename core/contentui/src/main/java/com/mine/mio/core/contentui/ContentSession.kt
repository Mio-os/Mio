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
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    private val gate = Any()
    private val updates = Channel<ContentRequest>(Channel.CONFLATED)
    private val mutableState = MutableStateFlow(ContentState<T>())
    val state: StateFlow<ContentState<T>> = mutableState.asStateFlow()
    private var revision = 0L
    private var epoch = 0L
    private var closed = false
    private val worker: Job = scope.launch {
        for (request in updates) {
            if (!isCurrentChain(request)) continue
            if (mutableState.value.committed?.request == request) continue
            try {
                val prepared = withContext(dispatcher) { compiler.prepare(request) }
                commit(request, prepared)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                synchronized(gate) {
                    val current = mutableState.value
                    if (!closed && current.requested == request) {
                        mutableState.value = current.copy(failure = ContentFailure(request, failure))
                    }
                }
            }
        }
    }

    /** Returns the existing request for identical input; large strings never enter SavedState. */
    fun update(input: ContentInput): ContentRequest = synchronized(gate) {
        check(!closed) { "Content session is closed" }
        val current = mutableState.value
        val previous = current.requested
        if (previous?.input == input) return@synchronized previous
        if (previous == null || !continues(previous.input, input)) epoch++
        val request = ContentRequest(input, epoch, ++revision)
        val readable = current.committed.takeIf { it?.request?.input?.documentKey == input.documentKey }
        mutableState.value = ContentState(requested = request, committed = readable)
        try {
            val cached = compiler.cached(request)
            if (cached != null) commit(request, cached) else check(updates.trySend(request).isSuccess)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            mutableState.value = mutableState.value.copy(failure = ContentFailure(request, failure))
        }
        request
    }

    private fun continues(previous: ContentInput, next: ContentInput): Boolean =
        previous.documentKey == next.documentKey && previous.configurationKey == next.configurationKey &&
            (!previous.sourceFinished || next == previous) && next.text.startsWith(previous.text)

    private fun isCurrentChain(request: ContentRequest): Boolean = synchronized(gate) {
        !closed && request.epoch == mutableState.value.requested?.epoch
    }

    private fun commit(request: ContentRequest, value: T) = synchronized(gate) {
        if (closed) return@synchronized
        val current = mutableState.value
        val latest = current.requested ?: return@synchronized
        if (request.epoch != latest.epoch || request.revision <= (current.committed?.request?.revision ?: 0L)) {
            return@synchronized
        }
        // A valid prefix is readable even when a newer append is already queued.
        if (!latest.input.text.startsWith(request.input.text)) return@synchronized
        mutableState.value = current.copy(committed = PreparedContent(request, value))
    }

    override fun close() {
        synchronized(gate) {
            if (closed) return
            closed = true
            updates.close()
        }
        worker.cancel()
    }
}
