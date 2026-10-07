package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.domain.prompt.regex.StRegexMapper
import com.mine.minechat.core.domain.prompt.worldbook.DepthGroup
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 阶段 E 行为测试：Kotlin 侧特有语义——文档化偏差（Python 轨迹 role=None、repo-miss
 * 导入期丢弃）、mapper 字段映射、未挂载块、内置默认预设「开箱即用」验收。
 * golden 已覆盖的展开矩阵这里不重复。
 */
class PresetBehaviorTest {

    private fun pe(
        idx: Int, identifier: String, content: String = "", marker: Boolean = false,
        enabled: Boolean = true, role: String = "system",
    ) = PresetEntry(
        entryIndex = idx, identifier = identifier,
        content = content, marker = marker, enabled = enabled, role = role)

    private fun stJson(text: String) = Json.parseToJsonElement(text.trimIndent())

    @Test
    fun `repo miss dropped at import keeps entry index positions`() {
        // 偏差：Python 保留 repo-miss 顺序项并轨迹「跳过·仓库无此条」；
        // Kotlin 导入期丢弃、entryIndex 保位 → 其余条目 idx 与 Python 对齐。
        val json = stJson("""
            {"name":"p","prompts":[{"identifier":"main","content":"主控"},
             {"identifier":"nsfw","content":""}],
             "prompt_order":[{"character_id":100001,"order":[
               {"identifier":"main","enabled":true},
               {"identifier":"ghost","enabled":true},
               {"identifier":"nsfw","enabled":true}]}]}
        """)
        val preset = StPresetMapper.map(json, "p1")
        assertEquals(listOf(0, 2), preset.entries.map { it.entryIndex })
        val r = PresetExpander.expand(preset.entries, emptyMap(), emptyList())
        assertEquals(
            listOf(Triple(0, "main", "OK role=system 2字符"),
                Triple(2, "nsfw", PresetExpander.SKIP_EMPTY)),
            r.trace.map { Triple(it.idx, it.identifier, it.result) })
    }

    @Test
    fun `role missing defaults to system not python none trace`() {
        // 偏差：Python 轨迹打印 OK role=None（消息 role 仍 p.get('role','system')）；
        // Kotlin role 非空默认 system → 轨迹 OK role=system。真实 ST 导出恒带 role。
        val json = stJson("""
            {"prompts":[{"identifier":"x","content":"abc"}],
             "prompt_order":[{"order":[{"identifier":"x","enabled":true}]}]}
        """)
        val e = StPresetMapper.map(json, "p2").entries.single()
        assertEquals("system", e.role)
        assertEquals("x", e.name) // name 缺省 = identifier
        val r = PresetExpander.expand(listOf(e), emptyMap(), emptyList())
        assertEquals("OK role=system 3字符", r.trace.single().result)
        assertEquals("system", r.msgs.single().role)
    }

    @Test
    fun `order item without enabled key is disabled like python`() {
        val json = stJson("""
            {"prompts":[{"identifier":"x","content":"c"}],
             "prompt_order":[{"order":[{"identifier":"x"}]}]}
        """)
        val preset = StPresetMapper.map(json, "p3")
        assertEquals(false, preset.entries.single().enabled)
        assertEquals(PresetExpander.SKIP_DISABLED,
            PresetExpander.expand(preset.entries, emptyMap(), emptyList())
                .trace.single().result)
        assertEquals(1, PresetExpander.expand(
            preset.entries, emptyMap(), emptyList(), onlyEnabled = false).msgs.size)
    }

    @Test
    fun `unmounted repo prompts appended after mounted with index offset`() {
        val json = stJson("""
            {"prompts":[{"identifier":"a","content":"A"},
             {"identifier":"loose","content":"L"},{"identifier":"b","content":"B"}],
             "prompt_order":[{"order":[{"identifier":"a","enabled":true},
               {"identifier":"b","enabled":true}]}]}
        """)
        val preset = StPresetMapper.map(json, "p4")
        assertEquals(listOf("a", "b", "loose"), preset.entries.map { it.identifier })
        assertEquals(listOf(0, 1, 2), preset.entries.map { it.entryIndex })
        assertEquals(listOf(true, true, false), preset.entries.map { it.mounted })
    }

    @Test
    fun `group selection prefers matching id then first group`() {
        val json = stJson("""
            {"prompts":[{"identifier":"a","content":"A"},{"identifier":"b","content":"B"}],
             "prompt_order":[{"character_id":100000,"order":[{"identifier":"a","enabled":true}]},
               {"character_id":100001,"order":[{"identifier":"b","enabled":true}]}]}
        """)
        fun mounted(presetId: String, groupId: Int) =
            StPresetMapper.map(json, presetId, groupId).entries
                .filter { it.mounted }.map { it.identifier }
        assertEquals(listOf("b"), mounted("p5", StPresetMapper.DEFAULT_GROUP_ID))
        assertEquals(listOf("a"), mounted("p5", 100000))
        // prompt_order 缺失 → 空顺序，仓库全部未挂载
        val noOrder = stJson("""{"prompts":[{"identifier":"a","content":"A"}]}""")
        assertEquals(listOf(false), StPresetMapper.map(noOrder, "p6").entries.map { it.mounted })
    }

    @Test
    fun `duplicate repo identifier last wins like python dict`() {
        val json = stJson("""
            {"prompts":[{"identifier":"x","content":"第一份"},
             {"identifier":"x","content":"第二份"}],
             "prompt_order":[{"order":[{"identifier":"x","enabled":true}]}]}
        """)
        val r = PresetExpander.expand(StPresetMapper.map(json, "p7").entries,
            emptyMap(), emptyList())
        assertEquals("第二份", r.msgs.single().content)
    }

    @Test
    fun `slot lookup needs marker and key both present`() {
        // marker=false 的槽位标识符 → 用自有 content（Python `p.get('marker') and i in SLOT`）
        val plain = pe(0, "charDescription", content = "自有描述")
        assertEquals("自有描述", PresetExpander.expand(listOf(plain),
            mapOf("charDescription" to "槽位描述"), emptyList()).msgs.single().content)
        // marker=true 但槽位缺键（jailbreak 未被卡覆盖时）→ 回落预设自带词
        val jb = pe(1, "jailbreak", content = "预设越狱词", marker = true)
        assertEquals("预设越狱词",
            PresetExpander.expand(listOf(jb), emptyMap(), emptyList()).msgs.single().content)
        assertEquals("卡覆盖越狱词", PresetExpander.expand(listOf(jb),
            mapOf("jailbreak" to "卡覆盖越狱词"), emptyList()).msgs.single().content)
    }

    @Test
    fun `depth groups at same position keep incoming order`() {
        val g1 = DepthGroup(depth = 5, role = 0, entries = emptyList(), content = "组一")
        val g2 = DepthGroup(depth = 5, role = 2, entries = emptyList(), content = "组二")
        val r = PresetExpander.expand(listOf(pe(0, "chatHistory", marker = true)),
            emptyMap(), listOf(PresetExpander.ChatHistoryLine("user", "历史")),
            listOf(g1, g2))
        // depth5 > 历史 1 条 → 全钳到 pos0，按传入顺序连发后再跟历史
        assertEquals(listOf("WIDepth·d5", "WIDepth·d5", "chatHistory·user"),
            r.msgs.map { it.slot })
        assertEquals(listOf("system", "assistant", "user"), r.msgs.map { it.role })
    }

    @Test
    fun `prompt fields map to entry model`() {
        val json = stJson("""
            {"name":"预设名","prompts":[{"identifier":"x","name":"块名",
             "role":"assistant","content":"c","system_prompt":true,"marker":true,
             "injection_position":4,"injection_depth":2,"injection_order":50,
             "injection_trigger":["触发词甲"],"forbid_overrides":true}],
             "prompt_order":[{"order":[{"identifier":"x","enabled":true}]}]}
        """)
        val preset = StPresetMapper.map(json, "p8")
        assertEquals("预设名", preset.name)
        val e = preset.entries.single()
        assertEquals("块名", e.name)
        assertEquals("assistant", e.role)
        assertEquals(4, e.injectionPosition)
        assertEquals(2, e.injectionDepth)
        assertEquals(50, e.injectionOrder)
        assertEquals(listOf("触发词甲"), e.injectionTrigger)
        assertTrue(e.forbidOverrides && e.systemPrompt && e.marker)
    }

    @Test
    fun `default preset is usable out of the box`() {
        val preset = DefaultPresetFactory.create()
        assertEquals(DefaultPresetFactory.DEFAULT_PRESET_ID, preset.id)
        assertTrue(preset.isDefault)
        assertEquals(DefaultPresetFactory.DEFAULT_ORDER,
            preset.entries.map { it.identifier })
        assertEquals(listOf("enhanceDefinitions"),
            preset.entries.filter { !it.enabled }.map { it.identifier })
        val slots = mapOf(
            "worldInfoBefore" to "世界书前置", "worldInfoAfter" to "",
            "charDescription" to "卡描述", "charPersonality" to "卡性格",
            "scenario" to "", "personaDescription" to "",
            "dialogueExamples" to "示例", "main" to "应被忽略")
        val r = PresetExpander.expand(preset.entries, slots,
            listOf(PresetExpander.ChatHistoryLine("user", "你好")))
        // main marker=false → 自有引导词（槽位 main 键被无视）；jailbreak/nsfw 空内容；
        // personaDescription/scenario/worldInfoAfter 槽位空；enhanceDefinitions 停用
        assertEquals(listOf("main", "worldInfoBefore", "charDescription",
            "charPersonality", "dialogueExamples", "chatHistory·user"),
            r.msgs.map { it.slot })
        assertTrue(r.msgs.first().content.startsWith("Write "))
        fun resOf(id: String) = r.trace.first { it.identifier == id }.result
        assertEquals("OK role=system 3字符", resOf("charDescription"))
        assertEquals(PresetExpander.SKIP_SLOT_EMPTY, resOf("personaDescription"))
        assertEquals(PresetExpander.SKIP_SLOT_EMPTY, resOf("scenario"))
        assertEquals(PresetExpander.SKIP_SLOT_EMPTY, resOf("worldInfoAfter"))
        assertEquals(PresetExpander.SKIP_DISABLED, resOf("enhanceDefinitions"))
        assertEquals(PresetExpander.SKIP_EMPTY, resOf("nsfw"))
        assertEquals(PresetExpander.SKIP_EMPTY, resOf("jailbreak"))
        assertEquals("展开·user 2字符", resOf("chatHistory"))
    }

    @Test
    fun `template utility and config keys map while trimmed keys ignored`() {
        // 模板/实用提示词/配置根键全量入包；裁剪面键（seed/n/stop/max_context/
        // names_behavior/continue_prefill/function_calling/media_inlining）不建模即弃。
        val json = stJson("""
            {"temperature":0.7,"wi_format":"W{0}","squash_system_messages":true,
             "description_format":"D{{description}}","persona_format":"P{{persona}}",
             "personality_format":"PE{{personality}}","scenario_format":"S{{scenario}}",
             "impersonation_prompt":"I","group_nudge_prompt":"G","new_chat_prompt":"N",
             "new_group_chat_prompt":"NG","new_example_chat_prompt":"NE",
             "continue_nudge_prompt":"C","send_if_empty":"E",
             "seed":42,"n":3,"stop":["x"],"openai_max_context":8192,
             "names_behavior":2,"continue_prefill":true,
             "function_calling":true,"media_inlining":true}
        """)
        val p = StPresetMapper.map(json, "pt").modelParams
        assertEquals(0.7, p.temperature)
        assertEquals("W{0}", p.wiFormat)
        assertTrue(p.squashSystemMessages == true)
        assertEquals("D{{description}}", p.descriptionFormat)
        assertEquals("P{{persona}}", p.personaFormat)
        assertEquals("PE{{personality}}", p.personalityFormat)
        assertEquals("S{{scenario}}", p.scenarioFormat)
        assertEquals("I", p.impersonationPrompt)
        assertEquals("G", p.groupNudgePrompt)
        assertEquals("N", p.newChatPrompt)
        assertEquals("NG", p.newGroupChatPrompt)
        assertEquals("NE", p.newExampleChatPrompt)
        assertEquals("C", p.continueNudgePrompt)
        assertEquals("E", p.sendIfEmptyPrompt)
    }

    @Test
    fun `export writes templates skips null keys and round trips built-in regex`() {
        val preset = TavernPreset(
            id = "x", name = "浴室",
            modelParams = PresetModelParams(temperature = 1.0, descriptionFormat = "D{{description}}"),
        )
        val regex = listOf(
            RegexScript(
                id = "r1", name = "去思维链", findRegex = "<think>",
                placement = listOf(RegexPlacement.AI_OUTPUT),
            ),
        )
        val json = StPresetExporter.toJson(preset, regex)
        // 非空模板键回写；null 字段不落键；裁剪面键模型没有自然不出现
        assertEquals("D{{description}}", json["description_format"]?.jsonPrimitive?.content)
        assertFalse(json.containsKey("persona_format"))
        assertFalse(json.containsKey("seed"))
        // extensions.regex_scripts 再导入拿回（StRegexMapper.mapPresetBuiltIn 对称）
        val back = StRegexMapper.mapPresetBuiltIn(json, "预设正则").single()
        assertEquals("去思维链", back.name)
        assertEquals(listOf(RegexPlacement.AI_OUTPUT), back.placement)
        // 无内置正则 → 不写 extensions；采样键往返
        assertFalse(StPresetExporter.toJson(preset).containsKey("extensions"))
        assertEquals(1.0, StPresetMapper.map(json, "x2").modelParams.temperature)
    }

    /**
     * 身份面 ST 对齐（2026-10-07 手术）：prompts[] **只写 `identifier`**，不发明 ST 源码里不存在的
     * `id` 键（ST 全程按 `prompt.identifier` 索引——core/PromptManager.js 的 getPromptById /
     * getPromptOrderEntry / getPromptIndexById）；自建条目的 identifier 本身即本机签发的**裸 UUID**
     * （对齐 handleNewPrompt 的 `getUuidv4()`，无前缀），故导出→导入恒等。
     */
    @Test
    fun `export writes identifier only and round trips uuid custom entry`() {
        val custom = "6f1a0f2e-1111-4222-8333-444455556666"
        val preset = TavernPreset(
            id = "p1", name = "往返",
            entries = listOf(
                pe(0, "main", content = "主控", marker = true),
                pe(1, custom, content = "自定义块"),
            ),
        )
        val json = StPresetExporter.toJson(preset)
        val prompts = json["prompts"]!!.jsonArray
        prompts.forEach { assertFalse(it.jsonObject.containsKey("id"), "prompts[] 不该写 id 键：$it") }
        val identifiers = prompts.map { it.jsonObject.getValue("identifier").jsonPrimitive.content }
        assertEquals(listOf("main", custom), identifiers)
        // prompt_order 与 prompts[] 同源（组装按 identifier 匹配，两者必须同值）
        assertEquals(
            identifiers,
            json["prompt_order"]!!.jsonArray[0].jsonObject.getValue("order").jsonArray
                .map { it.jsonObject.getValue("identifier").jsonPrimitive.content },
        )
        // 往返：identifier 原样回来（条目身份就是它——无独立 id 字段，2026-10-07 乙案）
        val back = StPresetMapper.map(json, "p2")
        val backIds = back.entries.map { it.identifier }
        assertEquals(identifiers, backIds)
        assertEquals(identifiers.size, backIds.toSet().size) // 同一预设内唯一 ⇒ 可当编辑器 key
    }
}
