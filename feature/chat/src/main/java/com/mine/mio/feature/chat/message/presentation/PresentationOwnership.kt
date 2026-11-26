package com.mine.mio.feature.chat.message.presentation

import java.util.concurrent.ConcurrentHashMap

/** Mutable presentation cursors belong to a consumer and are never shared across windows. */
internal class PresentationOwnership {
    private class Owner {
        val cursors = HashMap<Any, PresentationCursor>()
    }

    private val owners = ConcurrentHashMap<ConsumerKey, Owner>()

    fun cursor(consumer: ConsumerKey, sourceKey: Any, initialRevealed: Int): PresentationCursor {
        val owner = owners.computeIfAbsent(consumer) { Owner() }
        return synchronized(owner) {
            owner.cursors.getOrPut(sourceKey) { PresentationCursor(consumer, initialRevealed) }
        }
    }

    fun releaseCursor(consumer: ConsumerKey, sourceKey: Any) {
        owners[consumer]?.let { owner -> synchronized(owner) { owner.cursors.remove(sourceKey) } }
    }

    fun release(consumer: ConsumerKey) {
        owners.remove(consumer)
    }

    fun clear() {
        owners.clear()
    }
}
