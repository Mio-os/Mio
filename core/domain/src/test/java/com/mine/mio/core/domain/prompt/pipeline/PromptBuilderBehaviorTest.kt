package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.TavernPreset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// PromptBuilder 行为测试：卡校验、cardOverride truthy、wrap/dropEmpty、
// 自定义预设深度注入、扩展提示词注入与 ChatInputMapper 接线面的边界语义。
class PromptBuilderBehaviorTest {

    // ── 构造助手 ──

    private fun card(
        name: String = "角色",
        firstMes: String = "开场",
        description: String = "",
    ) = PipelineCard(name = name, firstMes = firstMes, description = description)

    // ── 卡校验（偏差 1：单源，坏项不带 data./顶层. 前缀） ──

    @Test
    fun `card validation reports bare field names`() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            PromptBuilder.build(card(firstMes = ""), preset = null)
        }
        assertEquals(PromptBuilder.ERR_CARD_INVALID + "first_mes", ex.message)
    }

    @Test
    fun `cardRequire name-only tolerates blank greeting`() {
        val r = PromptBuilder.build(
            card(firstMes = "  ", description = "描述"), preset = null,
            config = PipelineConfig(cardRequire = listOf("name")))
        assertEquals("描述", r.messages.first { it.slot == "charDescription" }.content)
    }

    @Test
    fun `custom preset depth injection inserts entry relative to chat history tail`() {
        val preset = TavernPreset(
            id = "p",
            name = "depth",
            entries = listOf(
                PresetEntry(entryIndex = 0, identifier = "main", role = "system", content = "系统"),
                PresetEntry(entryIndex = 1, identifier = "chatHistory", marker = true),
                PresetEntry(
                    entryIndex = 2,
                    identifier = "depth_note",
                    role = "system",
                    content = "深度提醒:{{char}}",
                    injectionPosition = 1,
                    injectionDepth = 1,
                ),
            ),
        )
        val r = PromptBuilder.build(
            card = card(name = "爱丽丝"),
            preset = preset,
            history = listOf(
                PipelineHistoryMessage("user", "u1"),
                PipelineHistoryMessage("assistant", "a1"),
                PipelineHistoryMessage("user", "u2"),
            ),
        )
        assertEquals(
            listOf("系统", "u1", "a1", "深度提醒:爱丽丝", "u2"),
            r.messages.map { it.content },
        )
    }

    // ── 偏差 3：cardOverride 的 Python truthy 语义 ──

    @Test
    fun `cardOverride blank ignored whitespace applied`() {
        // '' → Python `if v:` falsy → 忽略，原描述保留
        val ignored = PromptBuilder.build(
            card(description = "原描述"), preset = null,
            config = PipelineConfig(cardOverride = mapOf("description" to "")))
        assertEquals("原描述", ignored.messages.first { it.slot == "charDescription" }.content)
        // ' ' → truthy → 生效（需关丢空才可见）
        val applied = PromptBuilder.build(
            card(description = "原描述"), preset = null,
            config = PipelineConfig(
                cardOverride = mapOf("description" to " "), dropEmpty = false))
        assertEquals(" ", applied.messages.first { it.slot == "charDescription" }.content)
    }

    // ── 偏差 4：wrap 空模板恒等 + dropEmpty=false 保留空消息 ──

    @Test
    fun `empty wrap template is identity`() {
        val r = PromptBuilder.build(
            card(), preset = null,
            history = listOf(PipelineHistoryMessage("user", "原话")),
            config = PipelineConfig(historyWrap = mapOf("user" to "")))
        assertEquals("原话", r.messages.first { it.role == "user" }.content)
    }

    @Test
    fun `dropEmpty false keeps blank messages`() {
        val r = PromptBuilder.build(
            card(description = ""), preset = null,
            config = PipelineConfig(dropEmpty = false))
        assertEquals("", r.messages.first { it.slot == "charDescription" }.content)
    }

    // ── {{user}}/{{persona}} 接线（config → 宏上下文 + 卡字段条目宏站位） ──

    @Test
    fun `userName and persona resolve in card fields`() {
        val r = PromptBuilder.build(
            card(description = "我是{{user}}，搭档{{char}}。设定：{{persona}}"), preset = null,
            config = PipelineConfig(userName = "张三", persona = "喜欢角色扮演"))
        assertEquals(
            "我是张三，搭档角色。设定：喜欢角色扮演",
            r.messages.first { it.slot == "charDescription" }.content)
    }

    @Test
    fun `card field entry content resolves via macro engine`() {
        // 卡字段条目 = 宏站位普通条目（B 方案）：组装期由步骤 10 宏引擎解析
        val preset = TavernPreset(
            id = "p", name = "p",
            entries = listOf(
                PresetEntry(entryIndex = 0, identifier = "personaDescription", content = "{{persona}}"),
                PresetEntry(entryIndex = 1, identifier = "charPersonality", content = "{{personality}}"),
            ),
        )
        val r = PromptBuilder.build(
            card().copy(personality = "外冷内热"), preset = preset,
            config = PipelineConfig(persona = "喜欢角色扮演"))
        assertEquals("喜欢角色扮演", r.messages.first { it.slot == "personaDescription" }.content)
        assertEquals("外冷内热", r.messages.first { it.slot == "charPersonality" }.content)
    }

    @Test
    fun `blank persona leaves card field entry dropped after macro resolve`() {
        // 宏站位内容解析为空 → 步骤 11 丢空（默认 dropEmpty）不进最终消息
        val preset = TavernPreset(
            id = "p", name = "p",
            entries = listOf(
                PresetEntry(entryIndex = 0, identifier = "personaDescription", content = "{{persona}}"),
            ),
        )
        val r = PromptBuilder.build(card(), preset = preset)
        assertTrue(r.messages.none { it.slot == "personaDescription" })
    }

    // ── ChatInputMapper 接线面 ──

    @Test
    fun `toPromptMessages attaches images to last user`() {
        val msgs = listOf(
            PipelineMessage("system", "s", "main"),
            PipelineMessage("user", "u1", "chatHistory·user"),
            PipelineMessage("assistant", "a", "chatHistory·assistant"),
            PipelineMessage("user", "u2", "chatHistory·user"))
        val out = ChatInputMapper.toPromptMessages(msgs, listOf(PromptImage("file://i")))
        assertEquals(4, out.size)
        assertTrue(out[1].images.isEmpty())
        assertEquals(listOf(PromptImage("file://i")), out[3].images)
        assertEquals(listOf("u2"), out[3].texts)
    }

    @Test
    fun `toPromptMessages appends image-only user when no user message`() {
        val out = ChatInputMapper.toPromptMessages(
            listOf(PipelineMessage("system", "s", "main")),
            listOf(PromptImage("file://i")))
        assertEquals(2, out.size)
        assertEquals("user", out[1].role)
        assertTrue(out[1].texts.isEmpty())
        assertEquals(listOf(PromptImage("file://i")), out[1].images)
    }

    @Test
    fun `historyOf maps roles and joins text parts`() {
        val history = listOf(
            ChatMessage("m1", ChatRole.User, listOf(
                ChatMessagePart.Text("第一段"),
                ChatMessagePart.Thinking("想"),
                ChatMessagePart.Text("第二段"))),
            ChatMessage("m2", ChatRole.Assistant, listOf(ChatMessagePart.Text("回复"))))
        assertEquals(
            listOf(
                PipelineHistoryMessage("user", "第一段\n第二段"),
                PipelineHistoryMessage("assistant", "回复")),
            ChatInputMapper.historyOf(history))
    }

    // 压缩摘要行必须作为一条 assistant 历史行进 prompt，否则历史会静默断掉且不报错。
    @Test
    fun `historyOf keeps summary text as assistant row`() {
        val history = listOf(
            ChatMessage("s1", ChatRole.Assistant, listOf(ChatMessagePart.Summary("早前发生的事", "g1", "g2"))),
            ChatMessage("m2", ChatRole.User, listOf(ChatMessagePart.Text("继续"))))
        assertEquals(
            listOf(
                PipelineHistoryMessage("assistant", "早前发生的事"),
                PipelineHistoryMessage("user", "继续")),
            ChatInputMapper.historyOf(history))
    }

    @Test
    fun `userInputOf splits text and images`() {
        val (text, images) = ChatInputMapper.userInputOf(listOf(
            ChatMessagePart.Text("看图"),
            ChatMessagePart.Image("file://a"),
            ChatMessagePart.Text("!"),
            ChatMessagePart.Image("file://b")))
        assertEquals("看图\n!", text)
        assertEquals(listOf(PromptImage("file://a"), PromptImage("file://b")), images)
    }
}
