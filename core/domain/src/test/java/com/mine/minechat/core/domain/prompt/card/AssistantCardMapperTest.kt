package com.mine.minechat.core.domain.prompt.card

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.UserProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

// AssistantCardMapper 收口单测：七字段三方向对拍、本机配置保留、管线/宏上下文映射，
// 外加 card_golden.json 全链金往返（字段零损）。
// 2026-11-11 卡字段裁剪：系统指令/附加信息等九项已退役，金往返只对拍保留字段。
class AssistantCardMapperTest {

    private val profile = UserProfile(name = "测试用户", persona = "用户设定")

    private val fields = CharacterCardFields(
        name = "爱丽丝",
        description = "角色描述",
        personality = "开朗",
        scenario = "背景",
        firstMessage = "你好！",
        mesExamples = "<START>示例",
        alternateGreetings = listOf("备用一", "备用二"),
    )

    // 本机配置浓样本：overlay/fromCard 都不得动这些位（采样已下沉模型级 #70 D11，助手不再带 temperature）。
    private val local = Assistant(
        id = "a1",
        name = "旧名",
        avatar = "/sdcard/a.png",
        modelId = "m1",
        background = "/bg.png",
        presetId = "p1",
        worldBookEnabled = false,
        referencedWorldBookIds = listOf("w1"),
    )

    @Test
    fun `fromCard fills all 7 card fields with clean local shell`() {
        val a = AssistantCardMapper.fromCard(fields, id = "new", modelId = "m9")
        assertEquals(fields.name, a.name)
        assertEquals(fields.description, a.description)
        assertEquals(fields.personality, a.personality)
        assertEquals(fields.scenario, a.scenario)
        assertEquals(fields.firstMessage, a.firstMessage)
        assertEquals(fields.mesExamples, a.mesExamples)
        assertEquals(fields.alternateGreetings, a.alternateGreetings)
        // 本机壳
        assertEquals("new", a.id)
        assertEquals("m9", a.modelId)
        assertEquals("", a.avatar)
    }

    @Test
    fun `overlay replaces 7 fields and keeps local config`() {
        val a = AssistantCardMapper.overlay(local, fields)
        assertEquals(fields.name, a.name)
        assertEquals(fields.description, a.description)
        assertEquals(fields.personality, a.personality)
        assertEquals(fields.scenario, a.scenario)
        assertEquals(fields.firstMessage, a.firstMessage)
        assertEquals(fields.mesExamples, a.mesExamples)
        assertEquals(fields.alternateGreetings, a.alternateGreetings)
        // 本机配置原样保留
        assertEquals("a1", a.id)
        assertEquals("m1", a.modelId)
        assertEquals("/sdcard/a.png", a.avatar)
        assertEquals("/bg.png", a.background)
        assertEquals("p1", a.presetId)
        assertEquals(false, a.worldBookEnabled)
        assertEquals(listOf("w1"), a.referencedWorldBookIds)
    }

    @Test
    fun `toCardFields is exact inverse of fromCard`() {
        val roundTripped = AssistantCardMapper.toCardFields(
            AssistantCardMapper.fromCard(fields, id = "x", modelId = "y"),
        )
        assertEquals(fields, roundTripped)
    }

    @Test
    fun `pipelineCardOf maps card fields`() {
        val card = AssistantCardMapper.pipelineCardOf(local)
        assertEquals(local.name, card.name)
        assertEquals(local.description, card.description)
        assertEquals(local.personality, card.personality)
        assertEquals(local.scenario, card.scenario)
        assertEquals(local.firstMessage, card.firstMes)
        assertEquals(local.mesExamples, card.mesExample)
    }

    @Test
    fun `macroContextOf maps card fields`() {
        val ctx = AssistantCardMapper.macroContextOf(local, profile)
        assertEquals(profile.name, ctx.user)
        assertEquals(profile.persona, ctx.persona)
        assertEquals(local.name, ctx.char)
        assertEquals(local.description, ctx.description)
        assertEquals(local.personality, ctx.personality)
        assertEquals(local.scenario, ctx.scenario)
        assertEquals(local.mesExamples, ctx.mesExamplesRaw)
    }

    // ── 金往返：真实卡材料（Python 合成 golden 7 用例）全链零损 ──

    private val cases: JsonArray = Json.parseToJsonElement(
        javaClass.classLoader.getResourceAsStream("card/card_golden.json")!!
            .reader(Charsets.UTF_8).readText()
    ).jsonArray

    @Test
    fun `golden round trip parse-assistant-writer preserves 7 fields`() {
        assertTrue(cases.size > 0)
        for (case in cases) {
            val c = case.jsonObject
            val id = c.str("id")
            val bytes = Base64.getDecoder().decode(c.str("fileBase64"))
            val original = CharacterCardJsonParser.parse(c.str("fileName"), bytes).fields
            val assistant = AssistantCardMapper.fromCard(original, id = "rt", modelId = "rt")
            val exported = CharacterCardWriter.toJson(assistant)
            val reparsed = CharacterCardJsonParser.parse(
                "rt.json", exported.toString().toByteArray(Charsets.UTF_8),
            )
            assertEquals(original, reparsed.fields, "case $id 字段金往返")
        }
    }

    private fun kotlinx.serialization.json.JsonObject.str(key: String) =
        this[key]!!.jsonPrimitive.content
}
