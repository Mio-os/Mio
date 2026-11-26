package com.mine.mio.feature.chat.message.parts

import androidx.a2ui.model.protocol.A2uiServerToClientMessage
import com.mine.mio.core.a2ui.A2uiEnvelopeCursor
import com.mine.mio.core.a2ui.A2uiEnvelopeReader

internal class PreparedA2ui(val result: A2uiEnvelopeReader.Result, val messages: List<A2uiServerToClientMessage?>)

/** Stored by the message host, including across item disposal. */
internal class A2uiPreparation {
    private val cursor = A2uiEnvelopeCursor()
    private var previous: PreparedA2ui? = null
    internal var parsedEnvelopeCount = 0
        private set
    @Synchronized fun prepare(raw: String): PreparedA2ui {
        val read = cursor.read(A2uiEnvelopeReader.blockBodyOf(raw))
        val old = previous
        val messages = read.envelopes.mapIndexed { index, envelope ->
            if (old?.result?.envelopes?.getOrNull(index) == envelope) old.messages[index]
            else { parsedEnvelopeCount++; A2uiEnvelopeMapper.parse(envelope) }
        }
        return PreparedA2ui(read, messages).also { previous = it }
    }
}
