package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.domain.prompt.worldbook.DepthGroup
import com.mine.minechat.core.model.PresetModelParams
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 阶段 E 预设 golden（9 用例，gen_preset_golden.py 调权威参考
 * st_pipeline/assembler.build() 产出期望；生成器与本文件同目录 resources/preset/）。
 *
 * Kotlin 侧链路：StPresetMapper.map（ST 原始 JSON → TavernPreset）
 * → mounted+entryIndex 升序 → PresetExpander.expand（slots/hist/depthGroups
 * 为生成器用 WI 模块权威函数自算的输入）→ 逐字段断言：
 *  - 展开轨迹 = report['预设']['展开轨迹']（idx/id/结果 逐字节）；
 *  - msgs = build() 返回的 squash 前消息（role/content/slot 逐字节）；
 *  - modelParams = 预设根键采样 + wi_format + squash_system_messages。
 *
 * 文档化偏差：Python 对 repo-miss 顺序项保留并轨迹「跳过·仓库无此条」，
 * Kotlin 导入时丢弃（entryIndex 保位）→ 对比前过滤期望轨迹中的该行（gates 用例）。
 */
class PresetGoldenTest {

    private val cases: JsonArray = run {
        val text = javaClass.classLoader
            .getResourceAsStream("preset/preset_golden.json")!!
            .bufferedReader().use { it.readText() }
        Json.parseToJsonElement(text).jsonObject["cases"]!!.jsonArray
    }

    @Test
    fun `all cases match python golden`() {
        for (case in cases) runCase(case.jsonObject)
    }

    private fun runCase(c: JsonObject) {
        val id = c.str("id")
        val expect = c["expect"]!!.jsonObject
        val preset = StPresetMapper.map(
            c["preset"]!!, presetId = "p-$id", groupId = c.intOr("groupId", 100001))
        assertParams(id, expect["params"]!!.jsonObject, preset.modelParams)

        val entries = preset.entries.filter { it.mounted }.sortedBy { it.entryIndex }
        val slots = c["slots"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
        val history = c["hist"]!!.jsonArray.map {
            PresetExpander.ChatHistoryLine(
                it.jsonObject.str("role"), it.jsonObject.str("content"))
        }
        val depthGroups = c["depthGroups"]!!.jsonArray.map {
            val g = it.jsonObject
            DepthGroup(
                depth = g.intOr("depth", 0), role = g.intOr("role", 0),
                entries = emptyList(), content = g.str("content"))
        }
        val result = PresetExpander.expand(
            entries, slots, history, depthGroups,
            onlyEnabled = c.boolOr("onlyEnabled", true))

        // 轨迹：过滤 repo-miss 行（Kotlin 导入期已消化，见 KDoc 偏差说明）
        val expectTrace = expect["trace"]!!.jsonArray.map { it.jsonObject }
            .filter { it.str("结果") != "跳过·仓库无此条" }
            .map { Triple(it.intOr("idx", -1), it.str("id"), it.str("结果")) }
        assertEquals(expectTrace,
            result.trace.map { Triple(it.idx, it.identifier, it.result) },
            "$id trace")
        val expectMsgs = expect["msgs"]!!.jsonArray.map { it.jsonObject }
            .map { Triple(it.str("role"), it.str("slot"), it.str("content")) }
        assertEquals(expectMsgs,
            result.msgs.map { Triple(it.role, it.slot, it.content) },
            "$id msgs")
    }

    // ── 参数包与断言助手 ──

    private fun assertParams(id: String, expect: JsonObject, p: PresetModelParams) {
        assertEquals(expect.dbl("temperature"), p.temperature, "$id temperature")
        assertEquals(expect.dbl("topP"), p.topP, "$id topP")
        assertEquals(expect.intN("topK"), p.topK, "$id topK")
        assertEquals(expect.dbl("topA"), p.topA, "$id topA")
        assertEquals(expect.dbl("minP"), p.minP, "$id minP")
        assertEquals(expect.dbl("repetitionPenalty"), p.repetitionPenalty,
            "$id repetitionPenalty")
        assertEquals(expect.dbl("frequencyPenalty"), p.frequencyPenalty,
            "$id frequencyPenalty")
        assertEquals(expect.dbl("presencePenalty"), p.presencePenalty,
            "$id presencePenalty")
        assertEquals(expect.intN("maxTokens"), p.maxTokens, "$id maxTokens")
        assertEquals(expect.boolN("stream"), p.stream, "$id stream")
        assertEquals(expect.strN("wiFormat"), p.wiFormat, "$id wiFormat")
        assertEquals(expect.boolN("squashSystemMessages"), p.squashSystemMessages,
            "$id squashSystemMessages")
    }

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.strN(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolOr(key: String, def: Boolean) =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: def
    private fun JsonObject.boolN(key: String) =
        (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.intOr(key: String, def: Int) =
        (this[key] as? JsonPrimitive)?.intOrNull ?: def
    private fun JsonObject.intN(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.dbl(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
}
