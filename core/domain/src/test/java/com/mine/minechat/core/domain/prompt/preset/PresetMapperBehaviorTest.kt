package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.domain.prompt.regex.StRegexMapper
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 预设导入/导出行为测试：Kotlin 特有偏差（repo-miss 导入期丢弃、role 缺省 system）、
// prompt 与配置根键字段映射、未挂载块与组选择、导出落键与往返保真。
class PresetMapperBehaviorTest {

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
    fun `template and utility keys dropped while sampling keys map`() {
        // B 方案：格式模板/实用提示词 12 键不建模即弃；采样与 squash 照常；裁剪面键（seed/n/stop…）不建模即弃。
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
        assertTrue(p.squashSystemMessages == true)
    }

    @Test
    fun `card field marker entries import as macro standing content entries`() {
        // B 方案：卡字段 marker 条目导入即转普通条目（marker=false），内容 = 对应宏站位；
        // 非空自有内容保留；结构性槽位（世界书）不动。
        val json = stJson("""
            {"prompts":[
             {"identifier":"charPersonality","name":"性格","content":"","marker":true},
             {"identifier":"worldInfoBefore","name":"世界书","content":"","marker":true},
             {"identifier":"charDescription","name":"描述","content":"自有内容","marker":true}],
             "prompt_order":[{"order":[
              {"identifier":"charPersonality","enabled":true},
              {"identifier":"worldInfoBefore","enabled":true},
              {"identifier":"charDescription","enabled":true}]}]}
        """)
        val entries = StPresetMapper.map(json, "pm").entries.associateBy { it.identifier }
        val personality = entries.getValue("charPersonality")
        assertFalse(personality.marker)
        assertEquals("{{personality}}", personality.content)
        val worldInfo = entries.getValue("worldInfoBefore")
        assertTrue(worldInfo.marker)
        assertEquals("", worldInfo.content)
        val description = entries.getValue("charDescription")
        assertFalse(description.marker)
        assertEquals("自有内容", description.content)
    }

    @Test
    fun `export skips dropped template keys and round trips built-in regex`() {
        val preset = TavernPreset(
            id = "x", name = "浴室",
            modelParams = PresetModelParams(temperature = 1.0),
        )
        val regex = listOf(
            RegexScript(
                id = "r1", name = "去思维链", findRegex = "<think>",
                placement = listOf(RegexPlacement.AI_OUTPUT),
            ),
        )
        val json = StPresetExporter.toJson(preset, regex)
        // 模板/实用提示词键已裁（B 方案）：导出不落；裁剪面键模型没有自然不出现
        assertFalse(json.containsKey("description_format"))
        assertFalse(json.containsKey("wi_format"))
        assertFalse(json.containsKey("impersonation_prompt"))
        assertFalse(json.containsKey("seed"))
        // extensions.regex_scripts 再导入拿回（StRegexMapper.mapPresetBuiltIn 对称）
        val back = StRegexMapper.mapPresetBuiltIn(json, "预设正则").single()
        assertEquals("去思维链", back.name)
        assertEquals(listOf(RegexPlacement.AI_OUTPUT), back.placement)
        // 无内置正则 → 不写 extensions；采样键往返
        assertFalse(StPresetExporter.toJson(preset).containsKey("extensions"))
        assertEquals(1.0, StPresetMapper.map(json, "x2").modelParams.temperature)
    }

    // 身份面 ST 对齐：prompts[] 只写 identifier（ST 按其索引，不发明 id 键）；
    // 自建条目 identifier 即本机签发裸 UUID → 导出→导入恒等。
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
        // 往返：identifier 原样回来（条目身份就是它——无独立 id 字段）
        val back = StPresetMapper.map(json, "p2")
        val backIds = back.entries.map { it.identifier }
        assertEquals(identifiers, backIds)
        assertEquals(identifiers.size, backIds.toSet().size) // 同一预设内唯一 ⇒ 可当编辑器 key
    }
}