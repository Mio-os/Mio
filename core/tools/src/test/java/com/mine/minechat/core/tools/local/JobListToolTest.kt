package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.tool.BackgroundJobCenter
import com.mine.minechat.core.domain.tool.BackgroundJobSnapshot
import com.mine.minechat.core.domain.tool.ToolCallContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// job_list 契约单测（#72 M5-B）：空提示 / 运行中计数与行格式 / 上限截断。
class JobListToolTest {

    private class FakeCenter : BackgroundJobCenter {
        var jobsValue: List<BackgroundJobSnapshot> = emptyList()
        override val jobs: StateFlow<List<BackgroundJobSnapshot>> = MutableStateFlow(emptyList())
        override suspend fun readOutput(id: String): String = ""
        override fun cancel(id: String) = Unit
    }

    private fun ctx(tool: JobListTool) = ToolCallContext(
        tool = tool,
        name = tool.definition.name,
        arguments = JsonObject(emptyMap()),
        sessionId = "s1",
    )

    private fun job(id: String, state: String, command: String = "tar -czf backup.tgz data") = BackgroundJobSnapshot(
        id = id,
        envId = "e1",
        command = command,
        state = state,
        startedAt = 0L,
        finishedAt = null,
        exit = null,
        error = null,
    )

    @Test
    fun `空作业给提示`() = runBlocking {
        val tool = JobListTool(FakeCenter())
        assertTrue("没有后台作业" in tool.invoke(JsonObject(emptyMap()), ctx(tool)).text)
    }

    @Test
    fun `运行中计数与行格式`() = runBlocking {
        val center = FakeCenter().apply {
            jobsValue = listOf(job("bg-1", "running"), job("bg-2", "finished").copy(exit = 0))
        }
        // StateFlow 假件：值走 jobsValue（MutableStateFlow 初值空——直接改用可变流）
        val flow = MutableStateFlow(center.jobsValue)
        val realCenter = object : BackgroundJobCenter {
            override val jobs: StateFlow<List<BackgroundJobSnapshot>> = flow
            override suspend fun readOutput(id: String): String = ""
            override fun cancel(id: String) = Unit
        }
        val tool = JobListTool(realCenter)
        val out = tool.invoke(JsonObject(emptyMap()), ctx(tool))
        assertTrue("运行中 1" in out.text, "运行中计数")
        assertTrue("[running]" in out.text && "bg-1" in out.text, "运行行")
        assertTrue("[finished]" in out.text && "exit=0" in out.text, "完成行带退出码")
        assertTrue("tar -czf" in out.text, "命令原文")
    }

    @Test
    fun `上限截断保最近`() = runBlocking {
        // 真实中心按 startedAt 降序（新作业在前）；假件同律：bg-25 最新
        val flow = MutableStateFlow(
            (1..25).map { job("bg-$it", "running").copy(startedAt = it.toLong()) }
                .sortedByDescending { it.startedAt },
        )
        val center = object : BackgroundJobCenter {
            override val jobs: StateFlow<List<BackgroundJobSnapshot>> = flow
            override suspend fun readOutput(id: String): String = ""
            override fun cancel(id: String) = Unit
        }
        val tool = JobListTool(center)
        val out = tool.invoke(JsonObject(emptyMap()), ctx(tool))
        assertTrue("共 25 个，仅列最近 20" in out.text, "超限提示")
        assertTrue("bg-25" in out.text, "保最近（列表头 = 最新）")
    }
}