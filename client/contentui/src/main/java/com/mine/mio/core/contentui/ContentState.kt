package com.mine.mio.core.contentui

/** Identity belongs to the caller. Changing text must not change [documentKey]. */
data class ContentInput(
    val documentKey: String,
    val text: String,
    val sourceFinished: Boolean = true,
    val configurationKey: String = "",
    val appendChainId: Long = 0L,
    val appendVersion: Long = 0L,
) {
    /** O(1) monotonic append proof when both inputs originate from the same append-only chain. */
    internal fun isProvenAppendOf(previous: ContentInput): Boolean =
        appendChainId != 0L &&
            appendChainId == previous.appendChainId &&
            appendVersion >= previous.appendVersion &&
            text.length >= previous.text.length
}

/** Allocated by one session, including a new epoch for edits or configuration changes. */
data class ContentRequest(val input: ContentInput, val epoch: Long, val revision: Long)

data class PreparedContent<T>(val request: ContentRequest, val value: T)

data class ContentFailure(val request: ContentRequest, val cause: Exception)

data class ContentState<T>(
    val requested: ContentRequest? = null,
    val committed: PreparedContent<T>? = null,
    val failure: ContentFailure? = null,
) {
    val isPreparing: Boolean get() = requested != null && committed?.request != requested && failure == null

    /** Preparation only. Layout and independent resources are acknowledged by the display host. */
    val finalPrepared: Boolean get() = requested?.input?.sourceFinished == true && committed?.request == requested
}

fun interface ContentCompiler<T> {
    suspend fun prepare(request: ContentRequest): T

    /** Cache or host-required initial snapshot preparation; must not wait for a background compiler. */
    fun cached(request: ContentRequest): T? = null
}
