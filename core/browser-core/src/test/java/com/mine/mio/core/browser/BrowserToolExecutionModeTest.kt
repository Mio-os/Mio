package com.mine.mio.core.browser

import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolExecutionMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BrowserToolExecutionModeTest {

    private fun stubBackend(): BrowserBackend = java.lang.reflect.Proxy.newProxyInstance(
        BrowserBackend::class.java.classLoader,
        arrayOf(BrowserBackend::class.java),
    ) { _, method, _ -> error("unused: ${method.name}") } as BrowserBackend

    @Test
    fun `browser_screenshot and browser_wait declare EXCLUSIVE while observe and read stay parallel AUTO`() {
        val byName = browserReadTools(stubBackend()).associateBy { it.definition.name }

        for (exclusiveName in listOf("browser_screenshot", "browser_wait")) {
            val def = byName.getValue(exclusiveName).definition
            assertEquals(ToolAccess.READ, def.access, "$exclusiveName must stay ToolAccess.READ")
            assertEquals(ToolExecutionMode.EXCLUSIVE, def.executionMode, "$exclusiveName must be EXCLUSIVE")
            assertEquals(ToolExecutionMode.EXCLUSIVE, def.effectiveExecutionMode())
        }
        for (parallelName in listOf("browser_observe", "browser_read")) {
            val def = byName.getValue(parallelName).definition
            assertEquals(ToolAccess.READ, def.access)
            assertEquals(ToolExecutionMode.AUTO, def.executionMode)
            assertEquals(ToolExecutionMode.PARALLEL, def.effectiveExecutionMode())
        }
    }
}
