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

/**
 * [AssistantCardMapper] 收口单测：16 字段三方向对拍（fromCard / overlay / toCardFields 互逆）、
 * 本机配置保留（overlay）、管线卡两路线 systemPrompt 分叉（st-boundary.md 路线铁律）、
 * 宏上下文映射（charPrompt 空白回落），外加 card_golden.json 七用例
 * 「parse → fromCard → toCardFields → CharacterCardWriter → parse」全链金往返（字段零损）。
 */
class AssistantCardMapperTest {

    private val profile = UserProfile(name = "测试用户", persona = "用户设定")

    private val fields = CharacterCardFields(
        name = "爱丽丝",
        description = "角色描述",
        personality = "开朗",
        scenario = "背景",
        firstMessage = "你好！",
        mesExamples = "<START>示例",
        systemPrompt = "卡系统提示",
        postHistoryInstructions = "后置指令",
        creatorNotes = "备注",
        alternateGreetings = listOf("备用一", "备用二"),
        groupOnlyGreetings = listOf("群聊"),
        nickname = "小爱",
        tags = listOf("女性", "奇幻"),
        creator = "作者",
        characterVersion = "1.0",
        source = "原作",
    )

    /** 本机配置浓样本：overlay/fromCard 都不得动这些位。 */
    private val local = Assistant(
        id = "a1",
        name = "旧名",
        avatar = "/sdcard/a.png",
        systemPrompt = "本机系统提示",
        modelId = "m1",
        background = "/bg.png",
        temperature = 0.7f,
        presetId = "p1",
        worldBookEnabled = false,
        referencedWorldBookIds = listOf("w1"),
    )

    @Test
    fun `fromCard fills all 16 card fields with clean local shell`() {
        val a = AssistantCardMapper.fromCard(fields, id = "new", modelId = "m9")
        assertEquals(fields.name, a.name)
        assertEquals(fields.description, a.description)
        assertEquals(fields.personality, a.personality)
        assertEquals(fields.scenario, a.scenario)
        assertEquals(fields.firstMessage, a.firstMessage)
        assertEquals(fields.mesExamples, a.mesExamples)
        // 落位：卡的 system_prompt → mainPromptOverride（助手原生 systemPrompt 不属卡面）
        assertEquals(fields.systemPrompt, a.mainPromptOverride)
        assertEquals("", a.systemPrompt)
        assertEquals(fields.postHistoryInstructions, a.postHistoryInstructions)
        assertEquals(fields.creatorNotes, a.creatorNotes)
        assertEquals(fields.alternateGreetings, a.alternateGreetings)
        assertEquals(fields.groupOnlyGreetings, a.groupOnlyGreetings)
        assertEquals(fields.nickname, a.nickname)
        assertEquals(fields.tags, a.cardTags)
        assertEquals(fields.creator, a.creator)
        assertEquals(fields.characterVersion, a.characterVersion)
        assertEquals(fields.source, a.source)
        // 本机壳
        assertEquals("new", a.id)
        assertEquals("m9", a.modelId)
        assertEquals("", a.avatar)
    }

    @Test
    fun `overlay replaces 16 fields and keeps local config`() {
        val a = AssistantCardMapper.overlay(local, fields)
        assertEquals(fields.name, a.name)
        assertEquals(fields.description, a.description)
        assertEquals(fields.personality, a.personality)
        assertEquals(fields.scenario, a.scenario)
        assertEquals(fields.firstMessage, a.firstMessage)
        assertEquals(fields.mesExamples, a.mesExamples)
        assertEquals(fields.systemPrompt, a.mainPromptOverride)
        assertEquals(fields.postHistoryInstructions, a.postHistoryInstructions)
        assertEquals(fields.creatorNotes, a.creatorNotes)
        assertEquals(fields.alternateGreetings, a.alternateGreetings)
        assertEquals(fields.groupOnlyGreetings, a.groupOnlyGreetings)
        assertEquals(fields.nickname, a.nickname)
        assertEquals(fields.tags, a.cardTags)
        assertEquals(fields.creator, a.creator)
        assertEquals(fields.characterVersion, a.characterVersion)
        assertEquals(fields.source, a.source)
        // 本机配置原样保留
        assertEquals("a1", a.id)
        assertEquals("m1", a.modelId)
        assertEquals("/sdcard/a.png", a.avatar)
        assertEquals("本机系统提示", a.systemPrompt)
        assertEquals("/bg.png", a.background)
        assertEquals(0.7f, a.temperature)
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
    fun `pipelineCardOf forks systemPrompt by route`() {
        val both = local.copy(mainPromptOverride = "覆盖提示")
        // 预设路线：取 mainPromptOverride（卡 main prompt 作预设 main 槽覆盖位）
        assertEquals("覆盖提示", AssistantCardMapper.pipelineCardOf(both, simpleRoute = false).systemPrompt)
        // 简单路线：只取助手级「系统提示」（override 无预设可覆盖 ⇒ 整条落空）
        assertEquals("本机系统提示", AssistantCardMapper.pipelineCardOf(both, simpleRoute = true).systemPrompt)
        // override 空白：预设路线回落助手原生（卡导入置空时退助手提示）
        assertEquals(
            "本机系统提示",
            AssistantCardMapper.pipelineCardOf(local, simpleRoute = false).systemPrompt,
        )
        // 其余字段两路同构（10 字段直映）
        val preset = AssistantCardMapper.pipelineCardOf(both, simpleRoute = false)
        assertEquals(local.name, preset.name)
        assertEquals(local.description, preset.description)
        assertEquals(local.personality, preset.personality)
        assertEquals(local.scenario, preset.scenario)
        assertEquals(local.firstMessage, preset.firstMes)
        assertEquals(local.mesExamples, preset.mesExample)
        assertEquals(local.postHistoryInstructions, preset.postHistoryInstructions)
        assertEquals(local.creatorNotes, preset.creatorNotes)
        assertEquals(local.characterVersion, preset.characterVersion)
    }

    @Test
    fun `macroContextOf maps card fields and charPrompt fallback`() {
        val both = local.copy(mainPromptOverride = "覆盖提示")
        val ctx = AssistantCardMapper.macroContextOf(both, profile)
        assertEquals(profile.name, ctx.user)
        assertEquals(profile.persona, ctx.persona)
        assertEquals(local.name, ctx.char)
        assertEquals(local.description, ctx.description)
        assertEquals(local.personality, ctx.personality)
        assertEquals(local.scenario, ctx.scenario)
        assertEquals(local.mesExamples, ctx.mesExamplesRaw)
        assertEquals(local.postHistoryInstructions, ctx.charInstruction)
        assertEquals(local.creatorNotes, ctx.creatorNotes)
        assertEquals(local.characterVersion, ctx.charVersion)
        assertEquals("覆盖提示", ctx.charPrompt)
        // override 空白 → 回落助手原生系统提示
        assertEquals(
            "本机系统提示",
            AssistantCardMapper.macroContextOf(local, profile).charPrompt,
        )
    }

    // ── 金往返：真实卡材料（Python 合成 golden 7 用例）全链零损 ──

    private val cases: JsonArray = Json.parseToJsonElement(
        javaClass.classLoader.getResourceAsStream("card/card_golden.json")!!
            .reader(Charsets.UTF_8).readText()
    ).jsonArray

    @Test
    fun `golden round trip parse-assistant-writer preserves 16 fields`() {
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
