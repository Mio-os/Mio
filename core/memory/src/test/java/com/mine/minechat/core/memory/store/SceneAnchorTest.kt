package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.entity.MemorySceneEntity
import com.mine.minechat.core.model.MemoryScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 会话卡版本链契约（方案 D6）：锚祖先集选版 + 分叉互不污染 + trim 保最新 N 版。 */
class SceneAnchorTest {

    private fun repo(fakes: Fakes = Fakes()) = fakes to MemoryRepositoryImpl(fakes.file, fakes.scene, fakes.progress, FakeMemoryRunDao())

    private class Fakes(
        val file: FakeMemoryFileDao = FakeMemoryFileDao(),
        val scene: FakeMemorySceneDao = FakeMemorySceneDao(),
        val progress: FakeMemoryProgressDao = FakeMemoryProgressDao(),
        val runs: FakeMemoryRunDao = FakeMemoryRunDao(),
    )

    private fun entity(id: String, sessionId: String, anchor: String, at: Long, content: String = "v$id") =
        MemorySceneEntity(id = id, sessionId = sessionId, anchorMessageId = anchor, content = content, createdAt = at)

    @Test
    fun `选版取祖先集内最新锚`() = suspendTest {
        val (fakes, repo) = repo()
        fakes.scene.scenes += listOf(
            entity("a1", "s1", "m1", 100),
            entity("a2", "s1", "m2", 200),
        )
        val card = repo.readSceneCard("s1", setOf("m1", "m2"))
        assertNotNull(card)
        assertEquals("m2", card!!.anchorMessageId)
    }

    @Test
    fun `分叉后只认自己祖先链上的锚`() = suspendTest {
        val (fakes, repo) = repo()
        // 分叉点 m2 之后：A 分支 m3、B 分支 m4 各自改卡
        fakes.scene.scenes += listOf(
            entity("a1", "s1", "m2", 100),
            entity("a3", "s1", "m3", 300), // A 分支（m3）
            entity("a4", "s1", "m4", 400), // B 分支（m4）
        )
        // B 分支祖先集 = m1, m2, m4（不含 m3）
        val card = repo.readSceneCard("s1", setOf("m1", "m2", "m4"))
        assertEquals("m4", card!!.anchorMessageId)
        // A 分支祖先集 = m1, m2, m3（不含 m4）
        assertEquals("m3", repo.readSceneCard("s1", setOf("m1", "m2", "m3"))!!.anchorMessageId)
        // 刚分叉还没写过卡的分支 → 读分叉点版本
        assertEquals("m2", repo.readSceneCard("s1", setOf("m1", "m2", "m9"))!!.anchorMessageId)
    }

    @Test
    fun `无锚匹配返回 null`() = suspendTest {
        val (fakes, repo) = repo()
        fakes.scene.scenes += entity("a1", "s1", "m1", 100)
        assertNull(repo.readSceneCard("s1", setOf("mX")))
        assertNull(repo.readSceneCard("s2", setOf("m1")))
    }

    @Test
    fun `覆写追加新版本且最新可直读`() = suspendTest {
        val (fakes, repo) = repo()
        repo.writeSceneCard("s1", "m1", "第一版")
        repo.writeSceneCard("s1", "m2", "第二版")
        assertEquals("第二版", repo.readLatestSceneCard("s1")!!.content)
        assertEquals(2, fakes.scene.scenes.size)
    }

    @Test
    fun `版本裁到保留数`() = suspendTest {
        val (fakes, repo) = repo()
        repeat(25) { i -> repo.writeSceneCard("s1", "m$i", "v$i") }
        assertEquals(MemoryRepositoryImpl.SCENE_KEEP_VERSIONS, fakes.scene.scenes.size)
        assertEquals("v24", repo.readLatestSceneCard("s1")!!.content)
    }

    @Test
    fun `进度写入与会话清理`() = suspendTest {
        val (fakes, repo) = repo()
        recordProgress(fakes.progress, MemoryScope.session("s1"), listOf("m1", "m2"))
        recordProgress(fakes.progress, MemoryScope.global(), listOf("m1"))
        assertEquals(listOf("m1", "m2"), fakes.progress.getConsolidatedMessageIds("SESSION", "s1"))
        repo.writeSceneCard("s1", "m2", "v")
        repo.deleteSessionMemory("s1")
        assertTrue(fakes.scene.scenes.isEmpty())
        assertTrue(fakes.progress.getConsolidatedMessageIds("SESSION", "s1").isEmpty())
        // GLOBAL 域进度不受会话清理影响
        assertEquals(listOf("m1"), fakes.progress.getConsolidatedMessageIds("GLOBAL", ""))
    }
}

private fun suspendTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
