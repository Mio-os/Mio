package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.preset.PresetExpander
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.PromptImage
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 阶段 F 行为测试：锁定 [PromptBuilder] KDoc 的文档化偏差与 [ChatInputMapper] 接线面
 * （golden 之外的边界语义，逐条对应权威 assembler.py 的忠实点）：
 *  1. 卡校验单源（坏项=裸字段名，前缀逐字一致）与 cardRequire 容忍度；
 *  2. 无「历史 early 正则」——世界书激活扫描看的是正则前原文（方案 §4.2 步骤 5 不实现）；
 *  3. cardOverride 的 Python truthy 语义（'' 忽略、' ' 生效）；
 *  4. historyWrap 空模板 = 恒等；dropEmpty=false 保留空消息；
 *  5. 扩展提示词按 EXT_KEYS 序注入、未知键忽略；
 *  6. Mapper：图片挂最后一条 user（无则补挂）、角色/文本块映射、输入拆分。
 */
class PromptBuilderBehaviorTest {

    // ── 构造助手 ──

    private fun card(
        name: String = "角色",
        firstMes: String = "开场",
        description: String = "",
    ) = PipelineCard(name = name, firstMes = firstMes, description = description)

    /** 全 marker 槽位预设（chatHistory 由展开器特判，其余槽位动态取内容）。 */
    private fun slotPreset(vararg identifiers: String) = TavernPreset(
        id = "p", name = "p",
        entries = identifiers.mapIndexed { i, id ->
            PresetEntry(entryIndex = i, id = id, identifier = id, marker = true)
        })

    private fun afterEntry(uid: String, keys: List<String>, content: String) =
        WorldBookEntry(entryId = uid, keys = keys, content = content)

    private fun charBook(vararg entries: WorldBookEntry) =
        WorldBook(id = "b", name = "b", entries = entries.toList())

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

    // ── 偏差 2：正则不先跑历史，激活扫描看原文 ──

    @Test
    fun `activation scans pre-regex history text`() {
        // 脚本把扫描关键词 咖啡→茶（placement=[1]，WI 通道不执行它）；
        // 若存在「历史 early 正则」，键条目将因扫描文本变『来杯茶』而不激活。
        val scripts = listOf(RegexScript(
            id = "r", name = "r", findRegex = "咖啡", replaceString = "茶",
            placement = listOf(RegexPlacement.USER_INPUT)))
        val r = PromptBuilder.build(
            card = card(description = "描述"),
            preset = slotPreset("worldInfoAfter", "chatHistory"),
            characterBooks = listOf(charBook(afterEntry("k1", listOf("咖啡"), "咖啡条目"))),
            regexScripts = scripts,
            history = listOf(PipelineHistoryMessage("user", "来杯咖啡")),
            config = PipelineConfig(regexExecute = true))
        // 激活成功（槽位有消息）；WI 系统块不吃聊天正则（ST 路由，偏差 5）→ 条目保持原文
        assertEquals("咖啡条目", r.messages.first { it.slot == "worldInfoAfter" }.content)
        // user 聊天行命中 placement=[1] → 步骤 9 改写
        assertEquals("来杯茶", r.messages.first { it.slot == "chatHistory·user" }.content)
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

    // ── 偏差 5：扩展提示词按 EXT_KEYS 序注入，未知键忽略 ──

    @Test
    fun `ext prompts follow EXT_KEYS order and ignore unknown keys`() {
        val r = PromptBuilder.build(
            card(), preset = null,
            config = PipelineConfig(extensionPrompts = mapOf(
                "chromadb" to "向量库", "1_memory" to "记忆", "unknown_key" to "X")))
        val slots = r.messages.map { it.slot }
        assertTrue(slots.indexOf("1_memory") < slots.indexOf("chromadb"))
        assertTrue("unknown_key" !in slots)
        assertEquals("记忆", r.messages.first { it.slot == "1_memory" }.content)
    }

    // ── {{user}}/{{persona}} 接线（config → 宏上下文 + personaDescription 槽） ──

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
    fun `personaDescription slot wraps persona with personaFormat`() {
        val preset = slotPreset("personaDescription").copy(
            modelParams = PresetModelParams(personaFormat = "用户人设：{{persona}}"))
        val r = PromptBuilder.build(
            card(), preset = preset, config = PipelineConfig(persona = "喜欢角色扮演"))
        assertEquals("用户人设：喜欢角色扮演", r.messages.first { it.slot == "personaDescription" }.content)
        // personaFormat 未设置（null）→ 回落 DEFAULT_PERSONA_FORMAT "{{persona}}" = 恒等包装
        val dft = PromptBuilder.build(
            card(), preset = slotPreset("personaDescription"), config = PipelineConfig(persona = "喜欢角色扮演"))
        assertEquals("喜欢角色扮演", dft.messages.first { it.slot == "personaDescription" }.content)
    }

    @Test
    fun `blank persona leaves personaDescription slot skipped`() {
        // 默认配置（persona=""）→ 槽位空 → 展开器按 SKIP_SLOT_EMPTY 跳过（golden 行为不变）
        val r = PromptBuilder.build(card(), preset = slotPreset("personaDescription"))
        assertTrue(r.messages.none { it.slot == "personaDescription" })
        assertEquals(
            PresetExpander.SKIP_SLOT_EMPTY,
            r.trace.first { it.identifier == "personaDescription" }.result)
    }

    // ── 正则 macroEval 接线（步骤 9 + 世界书：替换串过宏，ST engine.js:444/:460） ──

    @Test
    fun `chat regex replacement macro folded via pipeline engine`() {
        // 替换串含 {{char}}：钩子 = 管线宏引擎（步骤 3 上下文 char=卡名）→ 折叠为卡名
        val scripts = listOf(RegexScript(
            id = "r", name = "r", findRegex = "X", replaceString = "[{{char}}]",
            placement = listOf(RegexPlacement.USER_INPUT)))
        val r = PromptBuilder.build(
            card = card(name = "角色"),
            preset = null,
            regexScripts = scripts,
            history = listOf(PipelineHistoryMessage("user", "X")),
            config = PipelineConfig(regexExecute = true))
        assertEquals("[角色]", r.messages.first { it.slot == "chatHistory·user" }.content)
    }

    @Test
    fun `worldbook regex replacement macro folded via pipeline engine`() {
        val scripts = listOf(RegexScript(
            id = "w", name = "w", findRegex = "X", replaceString = "{{char}}说",
            placement = listOf(RegexPlacement.WORLD_INFO)))
        val r = PromptBuilder.build(
            card = card(name = "角色"),
            preset = slotPreset("worldInfoAfter", "chatHistory"),
            characterBooks = listOf(charBook(afterEntry("k1", listOf("钥匙"), "X：条目"))),
            regexScripts = scripts,
            history = listOf(PipelineHistoryMessage("user", "钥匙")),
            config = PipelineConfig(regexExecute = true))
        assertEquals("角色说：条目", r.messages.first { it.slot == "worldInfoAfter" }.content)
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

    /**
     * 压缩摘要行（`role = Assistant` + 唯一 `Summary` part）必须**作为一条 assistant 历史行进 prompt**：
     * 它是模型这一轮的上下文主干（阶段 4 起 `ChatPromptAssembler` 只送 `ChainWindow.promptWindow` 那一段），
     * 若这里返回 null，摘要行会静默变空串 —— 模型看到的历史直接断掉，且不报错。
     */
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
