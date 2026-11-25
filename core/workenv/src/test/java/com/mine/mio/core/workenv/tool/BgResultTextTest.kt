package com.mine.mio.core.workenv.tool

import com.mine.mio.core.workenv.linuxenv.BackgroundJob
import com.mine.mio.core.workenv.linuxenv.BackgroundJobState
import java.io.File
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 后台作业回执：通知模式、状态行、输出切片 offset 语义。
class BgResultTextTest {

    private val tmpDir = Files.createTempDirectory("bgtext")

    private fun job(state: BackgroundJobState, file: File = tmpDir.resolve("bg-x.log").toFile()) = BackgroundJob(
        id = "bg-x",
        envId = "e1",
        command = "make",
        startedAt = 1_000L,
        state = state,
        exit = if (state == BackgroundJobState.RUNNING) null else 0,
        outputFile = file,
        error = null,
        finishedAt = if (state == BackgroundJobState.RUNNING) null else 3_000L,
        truncated = false,
    )

    @Test
    fun `启动回执带 jobId 文件路径与自动通知约定`() {
        val text = BgResultText.started(job(BackgroundJobState.RUNNING), notify = true)
        assertTrue("bg-x" in text)
        assertTrue("jobs/bg-x.log" in text)
        assertTrue("完成或失败后会自动通知" in text)
        assertTrue("结束当前轮" in text)
        assertTrue("不要反复查询" in text)
    }

    @Test
    fun `静默启动回执不承诺自动通知`() {
        val text = BgResultText.started(job(BackgroundJobState.RUNNING), notify = false)
        assertTrue("不会自动通知" in text)
        assertTrue("不要反复查询" in text)
    }

    @Test
    fun `三态状态行`() {
        assertTrue(BgResultText.status(job(BackgroundJobState.RUNNING)).startsWith("running"))
        assertTrue(BgResultText.status(job(BackgroundJobState.FINISHED)).startsWith("finished · exit=0"))
        val failed = job(BackgroundJobState.FAILED).copy(error = "镜像损坏")
        assertTrue(BgResultText.status(failed).startsWith("failed · 镜像损坏"))
        assertTrue(BgResultText.status(job(BackgroundJobState.CANCELLED)).startsWith("cancelled"))
    }

    @Test
    fun `取消话术`() {
        assertTrue("已请求取消" in BgResultText.cancelResult(job(BackgroundJobState.RUNNING)))
        assertTrue("无需取消" in BgResultText.cancelResult(job(BackgroundJobState.FINISHED)))
        assertTrue("无需取消" in BgResultText.cancelResult(job(BackgroundJobState.FAILED)))
    }

    @Test
    fun `运行中输出为空提示`() {
        assertEquals(BgResultText.RUNNING_NO_OUTPUT, BgResultText.output(job(BackgroundJobState.RUNNING), 0))
    }

    @Test
    fun `完成输出按 offset 切片且末尾有标记`() {
        val file = tmpDir.resolve("bg-x.log").toFile()
        file.writeText("0123456789")
        val text = BgResultText.output(job(BackgroundJobState.FINISHED, file), offset = 3)
        assertTrue("[offset=3]" in text)
        assertTrue("3456789" in text)
        assertTrue("已到末尾" in text)

        // 超过切片上限：返回下一 offset，不标末尾
        val bigFile = tmpDir.resolve("bg-big.log").toFile()
        bigFile.writeText("a".repeat(BgResultText.SLICE_MAX_CHARS + 10))
        val next = BgResultText.output(job(BackgroundJobState.FINISHED, bigFile), offset = 0)
        assertTrue("下次从 offset=${BgResultText.SLICE_MAX_CHARS} 继续" in next)
    }

    @Test
    fun `无输出文件时给无输出`() {
        val text = BgResultText.output(job(BackgroundJobState.FINISHED, tmpDir.resolve("missing.log").toFile()), 0)
        assertTrue("（无输出）" in text)
    }

    @Test
    fun `完成事件文案带状态与取货路径`() {
        val text = BgResultText.settledFinished(job(BackgroundJobState.FINISHED))
        assertTrue(text.startsWith("【后台作业完成】bg-x · exit=0"))
        assertTrue("jobs/bg-x.log" in text)
        assertTrue("workenv_bg_output" in text)
        // 截断标记透传
        val truncated = job(BackgroundJobState.FINISHED).copy(truncated = true)
        assertTrue("截断" in BgResultText.settledFinished(truncated))
    }

    @Test
    fun `失败事件文案带原因`() {
        val failed = job(BackgroundJobState.FAILED).copy(error = "超时终止（输出为超时前已产出的部分）")
        val text = BgResultText.settledFailed(failed)
        assertTrue(text.startsWith("【后台作业失败】bg-x · 超时终止"))
        assertTrue("jobs/bg-x.log" in text)
        assertTrue("workenv_bg_output" in text)
    }
}
