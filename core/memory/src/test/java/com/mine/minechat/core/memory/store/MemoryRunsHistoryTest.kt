package com.mine.minechat.core.memory.store

import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 沉淀历史（memory_runs，M3 后演进）：按域查倒序 + 清空只清本域（写入方 = scheduler 直用 DAO）。 */
class MemoryRunsHistoryTest {

    private class TestRunsFakes(
        val file: FakeMemoryFileDao = FakeMemoryFileDao(),
        val scene: FakeMemorySceneDao = FakeMemorySceneDao(),
        val progress: FakeMemoryProgressDao = FakeMemoryProgressDao(),
        val runs: FakeMemoryRunDao = FakeMemoryRunDao(),
    )

    @Test
    fun `runsFlow 按域过滤且倒序（entity ↔ run 映射）`() = runBlocking {
        val fakes = TestRunsFakes()
        val repo = MemoryRepositoryImpl(fakes.file, fakes.scene, fakes.progress, fakes.runs)
        val scope = MemoryScope.assistant("a1")
        fakes.runs.insert(runOf(scope, changedPaths = listOf("/characters/背景.md"), finishedAt = 100).toEntity())
        fakes.runs.insert(runOf(MemoryScope.global(), changedPaths = listOf("/world/事件.md"), finishedAt = 200).toEntity())
        fakes.runs.insert(runOf(scope, changedPaths = listOf("/user-view/用户.md"), finishedAt = 300).toEntity())

        val runs = repo.runsFlow(scope).first()

        assertEquals(2, runs.size)
        assertEquals(300, runs.first().finishedAt) // 倒序：最新在前
        assertTrue("/user-view/用户.md" in runs.first().changedPaths)
        assertEquals("/user-view/用户.md", runs.first().changedPaths.first()) // 换行分隔列还原
        assertEquals(1, repo.runsFlow(MemoryScope.global()).first().size)
    }

    @Test
    fun `clearRuns 只清本域不动记忆`() = runBlocking {
        val fakes = TestRunsFakes()
        val repo = MemoryRepositoryImpl(fakes.file, fakes.scene, fakes.progress, fakes.runs)
        val scope = MemoryScope.session("s1")
        fakes.runs.insert(runOf(scope, changedPaths = listOf("/notes/x.md"), finishedAt = 100).toEntity())
        fakes.runs.insert(runOf(MemoryScope.global(), changedPaths = listOf("/world/y.md"), finishedAt = 200).toEntity())
        fakes.file.upsert(
            com.mine.minechat.core.memory.entity.MemoryFileEntity(
                scopeType = "SESSION", scopeId = "s1", path = "/notes/x.md", content = "- 本局", updatedAt = 1,
            ),
        )

        repo.clearRuns(scope)

        assertEquals(0, repo.runsFlow(scope).first().size)
        assertEquals(1, repo.runsFlow(MemoryScope.global()).first().size)
        assertEquals(1, fakes.file.getByScope("SESSION", "s1").size) // 记忆本体不动
    }

    private fun runOf(scope: MemoryScope, changedPaths: List<String>, finishedAt: Long) = MemoryConsolidationRun(
        scope = scope,
        finishedAt = finishedAt,
        fullReview = false,
        changedPaths = changedPaths,
    )
}
