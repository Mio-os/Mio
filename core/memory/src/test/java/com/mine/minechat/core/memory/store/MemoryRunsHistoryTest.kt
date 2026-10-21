package com.mine.minechat.core.memory.store

import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.TokenUsage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 沉淀历史（memory_runs，M3 后演进）：按域查倒序 + 清空只清本域（写入方 = scheduler 直用 DAO）。 */
class MemoryRunsHistoryTest {

    private class TestRunsFakes(
        val file: FakeMemoryFileDao = FakeMemoryFileDao(),
        val progress: FakeMemoryProgressDao = FakeMemoryProgressDao(),
        val runs: FakeMemoryRunDao = FakeMemoryRunDao(),
    )

    @Test
    fun `runsFlow 按域过滤且倒序（entity ↔ run 映射）`() = runBlocking {
        val fakes = TestRunsFakes()
        val repo = MemoryRepositoryImpl(fakes.file, fakes.progress, fakes.runs)
        val scope = MemoryScope.assistant("a1")
        fakes.runs.insert(runOf(scope, changedFiles = listOf("背景"), finishedAt = 100).toEntity())
        fakes.runs.insert(runOf(MemoryScope.global(), changedFiles = listOf("事件"), finishedAt = 200).toEntity())
        fakes.runs.insert(runOf(scope, changedFiles = listOf("用户"), finishedAt = 300).toEntity())

        val runs = repo.runsFlow(scope).first()

        assertEquals(2, runs.size)
        assertEquals(300, runs.first().finishedAt) // 倒序：最新在前
        assertTrue("用户" in runs.first().changedFiles)
        assertEquals("用户", runs.first().changedFiles.first()) // 换行分隔列还原
        assertEquals(1, repo.runsFlow(MemoryScope.global()).first().size)
    }

    @Test
    fun `clearRuns 只清本域不动记忆`() = runBlocking {
        val fakes = TestRunsFakes()
        val repo = MemoryRepositoryImpl(fakes.file, fakes.progress, fakes.runs)
        val scope = MemoryScope.session("s1")
        fakes.runs.insert(runOf(scope, changedFiles = listOf("本局约定"), finishedAt = 100).toEntity())
        fakes.runs.insert(runOf(MemoryScope.global(), changedFiles = listOf("世界大事"), finishedAt = 200).toEntity())
        fakes.file.upsert(
            com.mine.minechat.core.memory.entity.MemoryFileEntity(
                scopeType = "SESSION", scopeId = "s1",
                category = "COMPREHENSIVE", name = "本局约定", content = "- 本局", updatedAt = 1,
            ),
        )

        repo.clearRuns(scope)

        assertEquals(0, repo.runsFlow(scope).first().size)
        assertEquals(1, repo.runsFlow(MemoryScope.global()).first().size)
        assertEquals(1, fakes.file.getByScope("SESSION", "s1").size) // 记忆本体不动
    }

    @Test
    fun `usage 两列往返映射（v5 T2）`() {
        val withUsage = runOf(MemoryScope.global(), changedFiles = listOf("背景"), finishedAt = 100)
            .copy(usage = TokenUsage(promptTokens = 1200, completionTokens = 48))
        val entity = withUsage.toEntity()
        assertEquals(1200, entity.usagePromptTokens)
        assertEquals(48, entity.usageCompletionTokens)
        assertEquals(TokenUsage(promptTokens = 1200, completionTokens = 48), entity.toDomain().usage)

        // 失败 run / 服务端不回 usage：两列 null，读回 usage = null（不硬造 0 账）
        val noUsage = runOf(MemoryScope.global(), changedFiles = listOf("背景"), finishedAt = 100).toEntity()
        assertNull(noUsage.usagePromptTokens)
        assertNull(noUsage.usageCompletionTokens)
        assertNull(noUsage.toDomain().usage)
    }

    private fun runOf(scope: MemoryScope, changedFiles: List<String>, finishedAt: Long) = MemoryConsolidationRun(
        scope = scope,
        finishedAt = finishedAt,
        fullReview = false,
        changedFiles = changedFiles,
    )
}
