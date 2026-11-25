package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RichActivationReadingTest {
    private fun host() = RichContentHost(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun oldLayerDisposalCannotReleaseTheReplacementReader() {
        val host = host()
        val released = mutableListOf<String>()
        host.requestActivation(RichActivationRequest.Html("first")) { released += "first" }
        val first = requireNotNull(host.activation.value)
        host.requestActivation(RichActivationRequest.Html("second")) { released += "second" }
        val second = requireNotNull(host.activation.value)
        assertEquals(listOf("first"), released)

        host.releaseActivationReading(first)
        assertEquals(listOf("first"), released)
        host.releaseActivationReading(second)
        host.dismiss()
        assertEquals(listOf("first", "second"), released)
    }

    @Test
    fun closingBeforeTheDialogIsComposedStillReleasesTheReaderOnce() {
        val host = host()
        var released = 0
        host.requestActivation(RichActivationRequest.Html("source")) { released++ }
        val activation = requireNotNull(host.activation.value)
        host.dismiss()
        host.releaseActivationReading(activation)
        host.dismiss()
        assertEquals(1, released)
    }
}
