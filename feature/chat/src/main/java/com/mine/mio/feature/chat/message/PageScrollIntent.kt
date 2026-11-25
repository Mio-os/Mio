package com.mine.mio.feature.chat.message

/** One database prefetch/load per real gesture; programmatic movement never starts a page. */
internal class PageScrollIntent {
    var direction: Int = 0
        private set
    private var warmed = false
    private var taken = false

    fun update(delta: Float, userInput: Boolean) {
        if (delta == 0f) return
        val received = if (delta > 0f) 1 else -1
        if (userInput) direction = received else if (received != direction) direction = 0
    }

    fun warmOnce(): Boolean {
        if (direction == 0 || warmed) return false
        warmed = true
        return true
    }

    fun takePage(): Boolean {
        if (direction == 0 || taken) return false
        taken = true
        return true
    }

    fun stop() { direction = 0; warmed = false; taken = false }
}
