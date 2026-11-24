package com.mine.mio.di

import com.mine.mio.core.domain.tool.GoalAccess
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.GoalContinuation
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.tools.local.GoalSetTool
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.koin.dsl.koinApplication
import org.koin.dsl.module

class GoalAuthorityWiringReproTest {
    @Test
    fun `production goal access keeps authority so a newly set goal continues`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        val app = koinApplication {
            modules(agentRuntimeModule, module { single<AgentKernel> { kernel } })
        }
        try {
            val tool = GoalSetTool(app.koin.get<GoalAccess>())
            val args = buildJsonObject { put("text", "Finish the research") }
            val context = RunContext.user("s")
            val result = tool.invoke(args, ToolCallContext(
                tool = tool, name = "goal_set", arguments = args, sessionId = "s", context = context,
            ))
            assertFalse(result.isError)
            var submissions = 0
            val continuation = GoalContinuation(kernel).apply {
                submitFn = { _, _, _, _ -> submissions++; true }
            }
            continuation.check("s")
            assertEquals(1, submissions, "A successful goal_set must continue without another user message")
            assertEquals(context.continuation(), kernel.goalFor("s").context("s"))
        } finally {
            app.close()
        }
    }
}
