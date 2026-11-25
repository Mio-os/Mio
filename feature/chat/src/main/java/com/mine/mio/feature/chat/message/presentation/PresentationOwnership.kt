package com.mine.mio.feature.chat.message.presentation

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Mutable presentation belongs to a consumer; payload equality, never text length, advances a row. */
internal class PresentationOwnership {
    private data class VersionedPayload(val payload: RowPayload, val revision: Long)
    private class Owner {
        val cursors = HashMap<Any, PresentationCursor>()
        val payloads = HashMap<RowKey, VersionedPayload>()
    }
    private val owners = ConcurrentHashMap<ConsumerKey, Owner>()
    private val revisions = AtomicLong()

    fun cursor(consumer: ConsumerKey, sourceKey: Any, initialRevealed: Int): PresentationCursor {
        val owner = owners.computeIfAbsent(consumer) { Owner() }
        return synchronized(owner) {
            owner.cursors.getOrPut(sourceKey) { PresentationCursor(consumer, initialRevealed) }
        }
    }

    fun releaseCursor(consumer: ConsumerKey, sourceKey: Any) {
        owners[consumer]?.let { owner -> synchronized(owner) { owner.cursors.remove(sourceKey) } }
    }

    fun revision(consumer: ConsumerKey, row: RowKey, payload: RowPayload): Long {
        val owner = owners.computeIfAbsent(consumer) { Owner() }
        return synchronized(owner) {
            val previous = owner.payloads[row]
            if (previous?.payload == payload) previous.revision else {
                revisions.incrementAndGet().also { owner.payloads[row] = VersionedPayload(payload, it) }
            }
        }
    }

    fun retainRows(consumer: ConsumerKey, rows: Set<RowKey>) {
        owners[consumer]?.let { owner -> synchronized(owner) { owner.payloads.keys.retainAll(rows) } }
    }

    fun release(consumer: ConsumerKey) { owners.remove(consumer) }
    fun clear() { owners.clear() }
}
