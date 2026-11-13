package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.workenv.linuxenv.BackgroundJob
import com.mine.minechat.core.workenv.linuxenv.BackgroundJobState
import java.io.File
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// bg_run 终态 → 完成事件映射（纯函数直钉）：FINISHED/FAILED 投事件，CANCELLED/RUNNING 不投
// （取消者已知：工具结果/后台中心面板——守卫设在此唯一入口）。
class WorkEnvBgRunToolTest {

    private val tmpDir = Files.createTempDirectory("bgevent")

    private fun job(state: BackgroundJobState) = BackgroundJob(
        id = "bg-x",
        envId = "e1",
        command = "make",
        startedAt = 1_000L,
        state = state,
        exit = if (state == BackgroundJobState.RUNNING) null else 0,
        outputFile = tmpDir.resolve("bg-x.log").toFile(),
        error = if (state == BackgroundJobState.FAILED) "镜像损坏" else null,
        finishedAt = if (state == BackgroundJobState.RUNNING) null else 3_000L,
        truncated = false,
    )

    @Test
    fun `完成态投 FINISHED 事件`() {
        val event = WorkEnvBgRunTool.settlementEvent(job(BackgroundJobState.FINISHED), "s1")

        assertEquals("bg-x", event?.jobId)
        assertEquals("s1", event?.sessionId)
        assertEquals(AgentEvent.Kind.FINISHED, event?.kind)
        assertEquals(AgentEvent.Source.BACKGROUND, event?.source)
        assertEquals(BgResultText.settledFinished(job(BackgroundJobState.FINISHED)), event?.text)
    }

    @Test
    fun `失败态投 FAILED 事件`() {
        val event = WorkEnvBgRunTool.settlementEvent(job(BackgroundJobState.FAILED), "s1")

        assertEquals(AgentEvent.Kind.FAILED, event?.kind)
        assertEquals(AgentEvent.Source.BACKGROUND, event?.source)
        assertEquals(BgResultText.settledFailed(job(BackgroundJobState.FAILED)), event?.text)
    }

    @Test
    fun `取消态与运行态不投事件`() {
        assertNull(WorkEnvBgRunTool.settlementEvent(job(BackgroundJobState.CANCELLED), "s1"))
        assertNull(WorkEnvBgRunTool.settlementEvent(job(BackgroundJobState.RUNNING), "s1"))
    }
}
