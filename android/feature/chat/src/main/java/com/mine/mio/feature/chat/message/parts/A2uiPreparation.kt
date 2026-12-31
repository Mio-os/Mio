package com.mine.mio.feature.chat.message.parts

import androidx.a2ui.model.protocol.A2uiServerToClientMessage
import com.mine.mio.feature.chat.message.parts.a2ui.A2uiEnvelopeCursor
import com.mine.mio.feature.chat.message.parts.a2ui.A2uiEnvelopeReader

internal class PreparedA2ui(val result: A2uiEnvelopeReader.Result, val messages: List<A2uiServerToClientMessage?>)

/** Stored by the message host, including across item disposal. */
internal class A2uiPreparation {
    private val cursor = A2uiEnvelopeCursor()
    private var lastRaw: String? = null
    private var previous: PreparedA2ui? = null
    internal var parsedEnvelopeCount = 0
        private set

    /** 同步快查：进屏前预热或同块复查直接命中，避免冷启动首帧退回异步占位条。 */
    @Synchronized fun peek(raw: String): PreparedA2ui? =
        if (lastRaw == raw) previous else null

    @Synchronized fun prepare(raw: String): PreparedA2ui {
        val cached = previous
        if (lastRaw == raw && cached != null) return cached
        val read = cursor.read(A2uiEnvelopeReader.blockBodyOf(raw))
        val messages = read.envelopes.mapIndexed { index, envelope ->
            if (cached?.result?.envelopes?.getOrNull(index) == envelope) cached.messages[index]
            else { parsedEnvelopeCount++; A2uiEnvelopeMapper.parse(envelope) }
        }
        return PreparedA2ui(read, messages).also {
            lastRaw = raw
            previous = it
        }
    }
}
