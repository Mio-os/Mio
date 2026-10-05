package com.mine.minechat.core.domain.prompt.pipeline

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 简单路线行为测试（2026-09-23 拍板形态，铁律见 st-boundary.md §1「预设 = ST 注入的唯一入口」）：
 * 锁定 [PromptBuilder.buildSimple] 的冻结语义——**未绑定预设的助手只发 助手级系统提示 + 历史，
 * 零注入**（无预设展开 / 无世界书 / 无聊天正则 / 无 squash），且与 [PromptBuilder.build] 的
 * `preset == null` 裸卡回退分支（发 charDescription，Python 参照形态、golden 锁定）**不是同一条路**。
 *
 * 零注入在这里是**结构性质**：本函数不接受预设/世界书/正则/扩展提示词任何入参，故测试无从构造
 * 「注入了什么」，只能断言输出面（槽位名单 + 条数）恰好是 system + 历史——这正是要锁的东西。
 */
class PromptBuilderSimpleRouteTest {

    private fun card(
        name: String = "角色",
        firstMes: String = "开场",
        systemPrompt: String = "",
    ) = PipelineCard(name = name, firstMes = firstMes, systemPrompt = systemPrompt)

    private val clientConfig = PipelineConfig(cardRequire = listOf("name"))

    private fun assemble(
        card: PipelineCard,
        history: List<PipelineHistoryMessage>,
        config: PipelineConfig = clientConfig,
    ) = PromptBuilder.buildSimple(card = card, history = history, config = config)

    // ── 输出面：system 在最上方，其余全是 chatHistory 行，一个注入槽都没有 ──

    @Test
    fun `system prompt goes first then history, with no injected slots`() {
        val r = assemble(
            card(systemPrompt = "你是猫娘"),
            listOf(
                PipelineHistoryMessage("user", "你好"),
                PipelineHistoryMessage("assistant", "喵")))

        assertEquals(listOf("system", "user", "assistant"), r.messages.map { it.role })
        assertEquals(
            listOf("simpleSystem", "chatHistory·user", "chatHistory·assistant"),
            r.messages.map { it.slot })
        assertEquals("你是猫娘", r.messages[0].content)
        assertEquals("你好", r.messages[1].content)
        assertEquals("喵", r.messages[2].content)
        // 预设路线/裸卡回退会出现的东西一个都不许有
        assertTrue(r.messages.none { it.slot in setOf("charDescription", "main", "jailbreak") })
        assertTrue(r.trace.isEmpty())
    }

    @Test
    fun `blank system prompt emits no system message at all`() {
        val r = assemble(
            card(systemPrompt = "   "),
            listOf(PipelineHistoryMessage("user", "只发历史")))

        assertEquals(listOf("chatHistory·user"), r.messages.map { it.slot })
    }

    // ── 宏照跑（文本层基础设施，非注入）：卡字段 + 历史 + {{input}} ──

    @Test
    fun `macros resolve in system prompt and history rows`() {
        val r = assemble(
            card(name = "猫娘", systemPrompt = "{{char}} 对 {{user}} 说话"),
            listOf(PipelineHistoryMessage("user", "{{user}} 来了")),
            clientConfig.copy(userName = "小明"))

        assertEquals("猫娘 对 小明 说话", r.messages[0].content)
        assertEquals("小明 来了", r.messages[1].content)
    }

    @Test
    fun `unresolved macros are reported`() {
        val r = assemble(
            card(systemPrompt = "{{不存在的宏}}"),
            listOf(PipelineHistoryMessage("user", "hi")))

        // 未替换宏按 build 同款口径上报（宏名不带 {{ }}，见 PromptBuilder 步骤 13）
        assertEquals(listOf("不存在的宏"), r.unresolvedMacros)
    }

    // ── 历史构造与 build 同款：from_card 空 assistant 回落开场白、strip 非空才保留 ──

    @Test
    fun `from_card empty assistant falls back to first_mes, blank rows dropped`() {
        val r = assemble(
            card(firstMes = "开场白", systemPrompt = "S"),
            listOf(
                PipelineHistoryMessage("assistant", "", fromCard = true),
                PipelineHistoryMessage("user", "   ")))

        assertEquals(listOf("system", "assistant"), r.messages.map { it.role })
        assertEquals("开场白", r.messages[1].content)
    }

    // ── 采样：恒手动三件套（无预设 ⇒ 无预设采样档）；默认 null = 键不进请求体 ──

    @Test
    fun `sampling is the manual triple`() {
        val manual = assemble(
            card(systemPrompt = "S"),
            emptyList(),
            clientConfig.copy(manualTemperature = 0.7, manualMaxTokens = 1024, manualStream = true))
        assertEquals(SamplingParams(temperature = 0.7, maxTokens = 1024, stream = true), manual.sampling)

        assertEquals(SamplingParams(), assemble(card(systemPrompt = "S"), emptyList()).sampling)
    }

    // ── 卡校验闸门与 build 同款（消息逐字一致）──

    @Test
    fun `card validation gate follows cardRequire`() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            assemble(card(name = ""), emptyList())
        }
        assertEquals(PromptBuilder.ERR_CARD_INVALID + "name", ex.message)

        // 默认 cardRequire 含 first_mes：空开场白在简单路线同样被拒（应用接线面传 ["name"] 才放行）
        val ex2 = assertThrows(IllegalArgumentException::class.java) {
            assemble(card(firstMes = ""), emptyList(), PipelineConfig())
        }
        assertEquals(PromptBuilder.ERR_CARD_INVALID + "first_mes", ex2.message)
    }
}