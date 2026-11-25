package com.mine.mio.core.kernel.wire

import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.kernel.KernelEventEnvelope
import com.mine.mio.core.kernel.KernelEventTypes
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.kernel.wire.agui.AguiWire
import com.mine.mio.core.model.RunOutputArtifact
import com.mine.mio.core.model.RunOutputOrigin
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KernelOutputWireTest {
    @Test
    fun `complete output wire roundtrip preserves identity artifacts and delivery origin`() {
        val event = KernelEvent.OutputReady("s", RunId("run"), "run/output/2", "complete body", listOf(
            RunOutputArtifact("image", "file:///image.png", "generate_image_advanced"),
            RunOutputArtifact("video", "https://example.test/video.mp4", "generate_video"),
        ), RunOutputOrigin("qq_bot", "request-1"))
        val envelope = KernelEventEnvelope(2, 123, event)
        val encoded = KernelWire.encode(envelope)
        assertEquals("run", encoded.runId)
        assertEquals(KernelEventTypes.OUTPUT_READY, encoded.type)
        assertEquals(event, KernelWire.decode(encoded))
        val state = AguiWire.State(openRunId = "run", msgOpen = true)
        assertEquals(AguiWire.Translation(emptyList(), state), AguiWire.translate(envelope, state),
            "AG-UI already consumes text deltas and must not repeat completed text")
    }

    @Test
    fun `missing optional output fields decode with empty media and no origin`() {
        val envelope = WireEnvelope(1, 2, "s", "run", KernelEventTypes.OUTPUT_READY, buildJsonObject {
            put("outputId", "run/output/1")
        })
        assertEquals(KernelEvent.OutputReady("s", RunId("run"), "run/output/1"), KernelWire.decode(envelope))
        assertTrue(KernelWire.decode(envelope) is KernelEvent.OutputReady)
    }
}
