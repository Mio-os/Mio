package com.mine.mio.core.runtime

import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.JobProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CompositeBackgroundJobCenterTest {

    private class FakeProvider(
        override val kind: JobKind = JobKind.MCP,
        initial: List<BackgroundJobSnapshot> = emptyList(),
    ) : JobProvider {
        override val jobs = MutableStateFlow(initial)
        val cancelled = mutableListOf<String>()
        override suspend fun readOutput(id: String): String =
            if (jobs.value.any { it.id == id }) "out:$id" else ""
        override fun cancel(id: String) {
            cancelled += id
        }
    }

    @Test
    fun `支持运行期热注册与 dispose 反注册 JobProvider 并按 startedAt 降序聚合`() = runTest {
        val base = FakeProvider(
            JobKind.SHELL,
            listOf(BackgroundJobSnapshot(id = "j1", state = "running", startedAt = 100L, kind = JobKind.SHELL)),
        )
        val center = CompositeBackgroundJobCenter(listOf(base), backgroundScope)
        assertEquals(listOf("j1"), center.jobs.first { it.size == 1 }.map { it.id })

        val dynamic = FakeProvider(
            JobKind.MEDIA,
            listOf(BackgroundJobSnapshot(id = "j2", state = "running", startedAt = 200L, kind = JobKind.MEDIA)),
        )
        val reg = center.registerProvider(dynamic)
        assertEquals(listOf("j2", "j1"), center.jobs.first { it.size == 2 }.map { it.id })
        assertEquals("out:j2", center.readOutput("j2"))

        center.cancel("j2")
        assertEquals(listOf("j2"), dynamic.cancelled)
        assertTrue(base.cancelled.isEmpty())

        reg.dispose()
        assertEquals(listOf("j1"), center.jobs.first { it.size == 1 }.map { it.id })
        assertEquals("", center.readOutput("j2"))
    }
}
