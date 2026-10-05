package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [DisplayMacroEvaluator] 非管线宏上下文锁定（两个消费端：显示端正则 macroEval 钩子 +
 * 编辑落库通道全文烘焙——ST script.js:8115 决策 A，design/功能/编辑落库通道/方案.md）：
 * update 注入面、聊天历史喂给、**烘焙幂等**（ST :8115 落库烘焙 + :3886 prompt 期对存储文
 * 重求值的安全性质）、未知宏 raw 保留、update 原地刷新（重组 / 编辑期新实例共用契约）。
 */
class DisplayMacroEvaluatorTest {

    private fun evaluator(
        char: String = "爱丽丝",
        user: String = "用户",
        messages: List<ChatMessage> = emptyList(),
    ) = DisplayMacroEvaluator().also {
        it.update(
            assistantName = char, userName = user, persona = "设定",
            modelName = "model-x", chatId = "chat-1", messages = messages,
        )
    }

    private fun text(id: String, role: ChatRole, content: String) =
        ChatMessage(id, role, listOf(ChatMessagePart.Text(content)))

    @Test
    fun `identity macros fold from update context`() {
        assertEquals(
            "我是用户，搭档爱丽丝，模型model-x，设定：设定",
            evaluator().eval("我是{{user}}，搭档{{char}}，模型{{model}}，设定：{{persona}}"),
        )
    }

    @Test
    fun `chat macros fold from fed timeline`() {
        val ev = evaluator(messages = listOf(
            text("m1", ChatRole.User, "你好"),
            text("m2", ChatRole.Assistant, "您好呀"),
        ))
        assertEquals("您好呀", ev.eval("{{lastMessage}}"))
    }

    @Test
    fun `bake is idempotent for prompt-stage re-evaluation`() {
        // 决策 A 的核心安全性质：烘焙后文本无 {{ 残留 → prompt 期 :3886 重求值 = 恒等
        val once = evaluator().eval("{{char}}对{{user}}说：{{newline}}欢迎")
        assertEquals("爱丽丝对用户说：\n欢迎", once)
        assertEquals(once, evaluator().eval(once))
    }

    @Test
    fun `unknown macro kept raw and plain text untouched`() {
        // {{chatId}} 在 ST 无宏注册（chatId 仅作 {{pick}} 哈希种子源，CoreMacros:147 getChatIdHash）
        // → 未知宏 raw 保留 = 引擎真值（116 例宏 golden 锁定的 ST 语义）
        assertEquals("{{nope}} {{chatId}} 普通文本", evaluator().eval("{{nope}} {{chatId}} 普通文本"))
    }

    @Test
    fun `update refreshes context in place`() {
        val ev = evaluator(char = "爱丽丝")
        assertEquals("爱丽丝", ev.eval("{{char}}"))
        ev.update(
            assistantName = "鲍勃", userName = "用户", persona = "设定",
            modelName = "model-x", chatId = "chat-1", messages = emptyList(),
        )
        assertEquals("鲍勃", ev.eval("{{char}}"))
    }
}
