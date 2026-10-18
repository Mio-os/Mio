package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * **删模型 / 删提供商 → 助手侧软引用不悬空**（2026-09-29）。
 *
 * 为什么必须有这条：`assistant.model_id` / `compress_model_id` 是软引用（无 FK），
 * 删模型时数据库**不会**替你清 —— 清漏了的表现是**静默型错配**：助手页胶囊按「id 能找到行吗」显示
 * 「未选择」，压缩可用性判据按「id 非空吗」显示「已配置」，同一行两个说法
 * （真机走查抓到的原貌）。不报错、不崩，只是不对，所以只能靠测试焊住。
 *
 * 驱动的是**真实的** [ModelRepositoryImpl] / [ProviderRepositoryImpl]（经 [TransactionRunner] 注入缝绕开 Room）。
 * 用例写法沿用本模块先例：[SummaryFoldRoundTripTest] 的「**先证明危险真实存在，再证明本实现躲开了它**」——
 * 每条断言前面先确认「删除前确实没有悬空行」，否则「清扫后没悬空」可能只是假绿
 * （比如清扫若跑在删除**之前**，模型行还在、无行可清，而断言照样过）。
 */
class OrphanModelRefTest {

    /** 事务直通 + 记录调用次数：纯 JVM 没有事务可开，但**必须**确认仓储真的走了这道缝（见 [transactionSeamIsUsed]）。 */
    private class RecordingTransaction : TransactionRunner {
        var runs = 0
        override suspend fun <R> run(block: suspend () -> R): R {
            runs++
            return block()
        }
    }

    /**
     * 盘面：提供商 p1（含 m1 / m2）、p2（含 m3）；三个助手分别引用 ——
     * a1 两列都指 p1 的模型、a2 只指聊天模型、a3 只指 p2 的压缩模型。
     * 生图引用（2026-10-18 图片生成）：a1 另指 p1 的 m1（跟聊天引用同模型，验证同删同清不误伤）。
     */
    private class Fixture {
        val models = FakeModelDao(listOf(modelRow("m1", "p1"), modelRow("m2", "p1"), modelRow("m3", "p2")))
        val providers = FakeProviderDao(listOf(providerRow("p1"), providerRow("p2", sortOrder = 1)), models)
        val assistants = FakeAssistantDao(models)
        val tx = RecordingTransaction()

        val modelRepo: ModelRepository = ModelRepositoryImpl(models, providers, assistants, tx)
        val providerRepo: ProviderRepository = ProviderRepositoryImpl(providers, assistants, tx)

        init {
            runBlocking {
                assistants.upsert(assistantRow("a1", modelId = "m1", compressModelId = "m2", imageModelId = "m1"))
                assistants.upsert(assistantRow("a2", modelId = "m2"))
                assistants.upsert(assistantRow("a3", compressModelId = "m3"))
            }
        }

        /** 删除**前**每条引用都指得到行 ⇒ 此刻清扫是空操作（这就是「危险还不存在」的证明）。 */
        fun assertNoOrphanYet() {
            val live = models.rows.mapTo(HashSet()) { it.id }
            assistants.rows.forEach { row ->
                assertTrue(row.modelId == null || row.modelId in live, "前置：${row.id} 的聊天模型引用不该已悬空")
                assertTrue(row.compressModelId.isEmpty() || row.compressModelId in live, "前置：${row.id} 的压缩模型引用不该已悬空")
                assertTrue(row.imageModelId.isEmpty() || row.imageModelId in live, "前置：${row.id} 的生图模型引用不该已悬空")
            }
        }

        fun assistant(id: String) = assistants.rows.first { it.id == id }
    }

    @Test
    fun `删模型清掉指向它的助手引用，不动别的`() = runBlocking {
        val f = Fixture()
        f.assertNoOrphanYet()

        f.modelRepo.delete("m1")

        // a1 的聊天引用被清成「未配置」（NULL，与 Mappers 的 ifBlank { null } 同值）；
        // 它的压缩引用仍指 m2（还活着）——清扫按「指得到行吗」判，不是「这行被删过吗」，
        // 所以同一次删除**不该连坐**指向别的模型的列。
        val a1 = f.assistant("a1")
        assertNull(a1.modelId, "a1 的聊天模型引用必须被清")
        assertEquals("m2", a1.compressModelId, "a1 的压缩模型引用指向仍在的 m2，不该被连坐")
        assertEquals("", a1.imageModelId, "a1 的生图模型引用同指被删的 m1 → 清成空串（2026-10-18 图片生成）")
        // a2 指向 m2（没被删）→ 原样；a3 只指 p2 的 m3 → 原样。
        assertEquals("m2", f.assistant("a2").modelId, "a2 指向仍在的 m2，不该被误伤")
        assertEquals("m3", f.assistant("a3").compressModelId, "a3 只碰 p2 的 m3，不该被误伤")
    }

    @Test
    fun `删提供商连带清掉指向其名下模型的引用`() = runBlocking {
        val f = Fixture()
        f.assertNoOrphanYet()

        f.providerRepo.delete("p1") // m1 / m2 随 FK 级联一起没

        assertEquals(listOf("m3"), f.models.rows.map { it.id }, "前置：级联应删掉 p1 名下的 m1 / m2")
        val a1 = f.assistant("a1")
        assertNull(a1.modelId, "a1 的聊天模型引用指向 m1（随提供商没了）→ 清")
        assertEquals("", a1.compressModelId, "a1 的压缩模型引用指向 m2（同样没了）→ 清成空串")
        assertEquals("", a1.imageModelId, "a1 的生图模型引用同随 p1 没了 → 清成空串")
        assertNull(f.assistant("a2").modelId, "a2 指向 m2 → 清")
        assertEquals("m3", f.assistant("a3").compressModelId, "a3 只碰 p2 的 m3，不该被误伤")
    }

    /**
     * 清扫必须与删除**同事务**：这条锁的是「仓储真的用了 [TransactionRunner]」。
     * 若日后有人图省事把 `tx.run { … }` 拆成两句直调，删除与清扫之间就出现了可落库的半成品态
     * （悬空引用已入库 / 引用被清而模型还在），本用例会红并指名道姓。
     */
    @Test
    fun `删除与清扫走同一道事务缝`() = runBlocking {
        val f = Fixture()

        f.modelRepo.delete("m1")
        f.providerRepo.delete("p2")

        assertEquals(2, f.tx.runs, "两次删除应各走一次事务（各含删除 + 清扫）")
    }

    /** 无悬空可清时清扫是空操作：助手行**逐字不动**（不能每次删模型都把全表助手重写一遍）。 */
    @Test
    fun `没有悬空引用时清扫不改任何助手行`() = runBlocking {
        val f = Fixture()
        f.models.rows.add(modelRow("m9", "p1")) // 谁都没引用的模型
        val snapshot = f.assistants.rows.toList()

        f.modelRepo.delete("m9")

        assertEquals(snapshot, f.assistants.rows, "没人引用的模型被删时，助手行必须逐字不动")
    }
}