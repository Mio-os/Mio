package com.mine.mio.core.a2ui

/** Retains closed envelopes; each appended character is scanned once, even inside an unfinished object. */
class A2uiEnvelopeCursor {
    private var source = ""
    private var scanned = 0
    private var start = -1
    private var depth = 0
    private var quoted = false
    private var escaped = false
    private var array = false
    private var ended = false
    private var fallback = false
    private val envelopes = ArrayList<String>()
    var scannedChars = 0L
        private set

    @Synchronized fun read(body: String): A2uiEnvelopeReader.Result {
        if (!body.startsWith(source)) reset()
        source = body
        if (fallback) return A2uiEnvelopeReader.read(body)
        while (scanned < body.length) {
            val at = scanned++
            val ch = body[at]
            scannedChars++
            if (quoted) {
                when { escaped -> escaped = false; ch == '\\' -> escaped = true; ch == '"' -> quoted = false }
                continue
            }
            if (ch in "“”‘’") return canonical(body)
            if (ended) { if (!ch.isWhitespace()) return canonical(body); continue }
            if (start < 0) {
                when {
                    ch.isWhitespace() || (array && ch == ',') -> Unit
                    ch == '[' && !array && envelopes.isEmpty() -> array = true
                    ch == ']' && array -> ended = true
                    ch == '{' -> { start = at; depth = 1 }
                    else -> return canonical(body)
                }
            } else when (ch) {
                '"' -> quoted = true
                '{', '[' -> depth++
                '}', ']' -> {
                    depth--
                    if (depth == 0) {
                        val element = A2uiEnvelopeReader.read(body.substring(start, scanned))
                        if (!element.complete || element.envelopes.size != 1) return canonical(body)
                        envelopes += element.envelopes.single()
                        start = -1
                        if (!array) ended = true
                    }
                }
            }
        }
        return A2uiEnvelopeReader.Result(envelopes.toList(), complete = ended)
    }

    private fun canonical(body: String): A2uiEnvelopeReader.Result {
        fallback = true // Keep the existing healing semantics for nonstandard input.
        return A2uiEnvelopeReader.read(body)
    }
    private fun reset() {
        source = ""; scanned = 0; start = -1; depth = 0; quoted = false; escaped = false
        array = false; ended = false; fallback = false; envelopes.clear()
    }
}
