package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 阶段 D 世界书 golden（18 用例，gen_worldbook_golden.py 调权威参考
 * st_pipeline/worldinfo.py 产出期望；生成器与本文件同目录 resources/worldbook/）。
 *
 * Kotlin 侧跑同一条链并逐字段断言逐字节一致：
 *  Collector.collect → Merger.merge → Merger.applyOverrides → onlyEnabled 过滤
 *  → Activator.activate（首轮逐条原因）/ activateRecursive
 *  → Layout.splitByPosition / join / formatWi → DepthGrouper.group → OUTLET 收集。
 *
 * tianshu_shape 用例 = 天书江湖录组装报告世界书段形状复现（16 条 2 停用、
 * uid15 常驻内容含「武斗会」→ 递归第 2 轮 uid4 追加末尾、BEFORE[3,13,5,4]）。
 *
 * **例外（不可用生成器重刷）**：`activation_gates` 用例的 expect 已按 **ST 真实语义**修订——
 * 关键词判中走 matchKeys（仅斜杠 `/re/flags` 格式当正则，"a.c" 为字面量不再命中 "aXc"），
 * Python 参照 worldinfo.py `_compile` 的「一切 key 皆大小写不敏感正则」为失真；
 * 修订理由见 [WorldBookActivator] KDoc 已知偏差（比照 PipelineGoldenTest regex 双例先例）。
 */
class WorldBookGoldenTest {

    private val cases: JsonArray = run {
        val text = javaClass.classLoader
            .getResourceAsStream("worldbook/worldbook_golden.json")!!
            .bufferedReader().use { it.readText() }
        Json.parseToJsonElement(text).jsonObject["cases"]!!.jsonArray
    }

    @Test
    fun `all cases match python golden`() {
        for (case in cases) runChain(case.jsonObject)
    }

    private fun runChain(c: JsonObject) {
        val id = c.str("id")
        val opts = c["options"]?.jsonObject ?: JsonObject(emptyMap())
        val expect = c["expect"]!!.jsonObject

        // ① 收集（书级 enabled 已退役为休眠字段，Collector 不过滤；fixture 原样传入）
        val allBooks = c["books"]!!.jsonArray.map { it.jsonObject }
        fun booksOf(src: String) = allBooks.filter { it.str("source") == src }.map { b ->
            WorldBook(
                id = b.str("id"), name = "",
                enabled = b.boolOr("bookEnabled", true),
                entries = b["entries"]!!.jsonArray.map { entryOf(it.jsonObject) },
            )
        }
        val buckets = WorldBookCollector.collect(
            characterBooks = booksOf("character"), globalBooks = booksOf("global"),
            chatBooks = booksOf("chat"), personaBooks = booksOf("persona"),
        )
        assertEquals(
            expect["stats"]!!.jsonObject.mapValues { it.value.jsonPrimitive.int },
            buckets.stats.entries.associate { (k, v) -> k.name to v },
            "$id stats",
        )

        // ② 合并排序 ③ position 覆盖 ④ onlyEnabled 过滤（assembler 消费顺序）
        val merged = WorldBookMerger.merge(
            buckets,
            strategy = MergeStrategy.fromStName(opts.strOrNull("strategy")),
            ascending = opts.boolOr("ascending", true),
            tieBreak = MergeTieBreak.fromStName(opts.strOrNull("tieBreak")),
        )
        assertEquals(expect.strList("mergedUidsBeforeFilter"), merged.map { it.uid },
            "$id mergedUidsBeforeFilter")
        val overrides = (opts["overrides"] as? JsonObject)?.mapValues {
            WorldInfoPosition.fromCode(it.value.jsonPrimitive.int)
        } ?: emptyMap()
        val hits = WorldBookMerger.applyOverrides(merged, overrides)
        assertEquals(
            expect["overrideHits"]!!.jsonArray.map { p ->
                p.jsonArray.let {
                    Triple(it[0].jsonPrimitive.content, it[1].jsonPrimitive.int, it[2].jsonPrimitive.int)
                }
            },
            hits.map { Triple(it.uid, it.oldPosition, it.newPosition) },
            "$id overrideHits",
        )
        val filtered =
            if (opts.boolOr("onlyEnabled", true)) merged.filter { it.enabled } else merged
        assertEquals(expect.strList("mergedUids"), filtered.map { it.uid }, "$id mergedUids")

        // ⑤ 激活：首轮逐条原因单独留档（递归终态会把未激活者统一记「未激活」）
        val scanText = opts.strOrNull("scanText") ?: ""
        val doActivation = opts.boolOr("doActivation", true)
        val firstSkipped =
            if (doActivation) WorldBookActivator.activate(filtered, scanText).second
            else emptyList()
        assertEquals(expect.pairList("firstRoundSkipped"), firstSkipped.pairs(),
            "$id firstRoundSkipped")
        val result = if (doActivation) {
            WorldBookActivator.activateRecursive(
                filtered, scanText, opts.intOr("maxRounds", WorldBookActivator.MAX_ROUNDS),
            )
        } else {
            ActivationResult(filtered, emptyList(), 0)
        }
        assertEquals(expect.strList("activatedUids"), result.activated.map { it.uid },
            "$id activatedUids")
        assertEquals(expect["rounds"]!!.jsonPrimitive.int, result.rounds, "$id rounds")
        assertEquals(expect.pairList("skipped"), result.skipped.pairs(), "$id skipped")

        // ⑥ 分位注入：8 位分桶 + BEFORE/AFTER 拼接包装 + AT_DEPTH 分组 + OUTLET 收集
        val byPos = WorldBookLayout.splitByPosition(result.activated)
        val expectByPos = expect["byPosition"]!!.jsonObject
        for (p in WorldInfoPosition.entries) {
            assertEquals(
                expectByPos[p.name]?.jsonArray?.map { it.jsonPrimitive.content }
                    ?: emptyList<String>(),
                byPos.getValue(p).map { it.uid }, "$id byPosition.${p.name}",
            )
        }
        val wiFormat = opts.strOrNull("wiFormat") ?: ""
        assertEquals(
            expect["joinedBefore"]!!.jsonPrimitive.content,
            WorldBookLayout.formatWi(
                WorldBookLayout.join(byPos.getValue(WorldInfoPosition.BEFORE)), wiFormat),
            "$id joinedBefore",
        )
        assertEquals(
            expect["joinedAfter"]!!.jsonPrimitive.content,
            WorldBookLayout.formatWi(
                WorldBookLayout.join(byPos.getValue(WorldInfoPosition.AFTER)), wiFormat),
            "$id joinedAfter",
        )
        val groups = WorldBookDepthGrouper.group(byPos.getValue(WorldInfoPosition.AT_DEPTH))
        val expGroups = expect["depthGroups"]!!.jsonArray
        assertEquals(expGroups.size, groups.size, "$id depthGroups.size")
        expGroups.forEachIndexed { i, el ->
            val g = el.jsonObject
            assertEquals(g["depth"]!!.jsonPrimitive.int, groups[i].depth, "$id group[$i].depth")
            assertEquals(g["role"]!!.jsonPrimitive.int, groups[i].role, "$id group[$i].role")
            assertEquals(g["uids"]!!.jsonArray.map { it.jsonPrimitive.content },
                groups[i].entries.map { it.uid }, "$id group[$i].uids")
            assertEquals(g["content"]!!.jsonPrimitive.content, groups[i].content,
                "$id group[$i].content")
        }
        assertEquals(
            expect["outlets"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content },
            byPos.getValue(WorldInfoPosition.OUTLET).associate { it.uid to it.content },
            "$id outlets",
        )
    }

    // ── fixture 解析与断言助手 ──

    private fun entryOf(o: JsonObject) = WorldBookEntry(
        entryId = o.str("uid"), title = o.strOrNull("title") ?: "",
        keys = o["keys"]!!.jsonArray.map { it.jsonPrimitive.content },
        keysecondary = o["keysecondary"]!!.jsonArray.map { it.jsonPrimitive.content },
        content = o.strOrNull("content") ?: "",
        enabled = o.boolOr("enabled", true), constant = o.boolOr("constant", false),
        selective = o.boolOr("selective", false),
        selectiveLogic = o.intOr("selectiveLogic", 0),
        position = WorldInfoPosition.fromCode(o.intOr("position", 1)),
        depth = o.intOr("depth", 4), role = o.intOr("role", 0),
        sortOrder = o.intOr("sortOrder", 100), probability = o.intOr("probability", 100),
        useProbability = o.boolOr("useProbability", false),
        caseSensitive = o.boolOr("caseSensitive", false),
        matchWholeWords = o.boolOr("matchWholeWords", false),
    )

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.strOrNull(key: String) =
        (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolOr(key: String, def: Boolean) =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: def
    private fun JsonObject.intOr(key: String, def: Int) =
        (this[key] as? JsonPrimitive)?.intOrNull ?: def
    private fun JsonObject.strList(key: String) =
        this[key]!!.jsonArray.map { it.jsonPrimitive.content }
    private fun JsonObject.pairList(key: String) = this[key]!!.jsonArray.map { p ->
        p.jsonArray.let { it[0].jsonPrimitive.content to it[1].jsonPrimitive.content }
    }
    private fun List<WorldInfoSkip>.pairs() = map { it.uid to it.reason }
}
