package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunOutputOrigin
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MediaTaskSettlementsTest {
    private val event = AgentEvent("job", "session", AgentEvent.Kind.FINISHED, "done", sourceTool = "generate_video")
    private val context = RunContext(userInitiated = true, outputOrigin = RunOutputOrigin("bot", "run"))

    @Test fun `完成早于注册仍保留插件来源且只发一次`() {
        val tracker = MediaTaskSettlements()
        assertNull(tracker.ready(event))
        assertTrue(tracker.track("job", context, false, "generate_image_advanced"))
        val delivered = requireNotNull(tracker.ready(event))
        assertEquals(context.continuation(), delivered.context)
        assertEquals("generate_image_advanced", delivered.sourceTool)
        assertFalse(delivered.notify)
        assertNull(tracker.ready(event))
        assertFalse(tracker.track("job", context, false, "generate_image_advanced"))
    }

    @Test fun `先注册后完成及重启活跃作业均只派发一次`() {
        val tracker = MediaTaskSettlements()
        assertTrue(tracker.track("job", context, true, ""))
        tracker.seedActive("job")
        assertEquals(context.continuation(), tracker.ready(event)?.context)
        assertNull(tracker.ready(event))
        tracker.seedActive("restored")
        val restored = requireNotNull(tracker.ready(event.copy(jobId = "restored")))
        assertEquals("generate_video", restored.sourceTool)
        assertNull(restored.context.outputOrigin)
        assertTrue(restored.notify)
    }
}
