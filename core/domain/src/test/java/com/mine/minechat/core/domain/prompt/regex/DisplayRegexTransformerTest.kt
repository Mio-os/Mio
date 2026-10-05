package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/**
 * 显示端正则通道锁定（[DisplayRegexTransformer]；语义出处 = ST script.js:1785-1814 +
 * engine.js:334-381，方案 B「渲染前临时变换 · 全换」）：
 * ephemerality 四象限（显示语境）、角色/思考位置路由、深度窗口（最新 = 0 + ST 未设守卫）、
 * disabled/串行序、非文本 part 免疫、无变化保实例、macroEval 钩子（显示端宏上下文）。
 */
class DisplayRegexTransformerTest {

    private fun script(
        name: String = "s",
        find: String,
        replace: String = "",
        trim: List<String> = emptyList(),
        placement: List<RegexPlacement> = emptyList(),
        markdownOnly: Boolean = false,
        promptOnly: Boolean = false,
        minDepth: Int? = null,
        maxDepth: Int? = null,
        disabled: Boolean = false,
    ) = RegexScript(
        id = name, name = name, findRegex = find, replaceString = replace,
        trimStrings = trim,
        placement = placement, disabled = disabled, scope = RegexScope.GLOBAL,
        markdownOnly = markdownOnly, promptOnly = promptOnly,
        minDepth = minDepth, maxDepth = maxDepth,
    )

    /** 聊天双位（多数用例的生效位）。 */
    private val bothChat = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT)

    private fun transform(
        role: ChatRole = ChatRole.Assistant,
        parts: List<ChatMessagePart>,
        depth: Int = 0,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)? = null,
    ) = DisplayRegexTransformer.transformParts(role, parts, depth, scripts, macroEval = macroEval)

    private fun singleText(parts: List<ChatMessagePart>) =
        (parts.single() as ChatMessagePart.Text).content

    // ── ephemerality 四象限（显示语境，ST engine.js:348-354 + 方案 B 默认脚本显示期补跑）──

    @Test
    fun `all quadrants except pure promptOnly transform`() {
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("描述"))
        fun run(md: Boolean, po: Boolean) = singleText(transform(
            parts = parts,
            scripts = listOf(script(find = "描述", replace = "皮肤", placement = bothChat, markdownOnly = md, promptOnly = po)),
        ))
        assertEquals("皮肤", run(md = false, po = false)) // 默认：ST 落库期改写，本 App 显示期补跑（净可见一致）
        assertEquals("皮肤", run(md = true, po = false))  // markdownOnly：ST 渲染分支 1 照跑
        assertEquals("描述", run(md = false, po = true))  // promptOnly：纯 prompt 修饰，显示免疫
        assertEquals("皮肤", run(md = true, po = true))   // 两者皆真：双通道照跑（八股抹除形态）
    }

    // ── 位置路由（ST script.js:1786-1800）──

    @Test
    fun `text routes by role and thinking routes to reasoning`() {
        val user = script(name = "u", find = "X", replace = "U", placement = listOf(RegexPlacement.USER_INPUT))
        val ai = script(name = "a", find = "X", replace = "A", placement = listOf(RegexPlacement.AI_OUTPUT))
        val reason = script(name = "r", find = "X", replace = "R", placement = listOf(RegexPlacement.REASONING))
        val scripts = listOf(user, ai, reason)
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("X"), ChatMessagePart.Thinking("X"))

        val asUser = transform(role = ChatRole.User, parts = parts, scripts = scripts)
        assertEquals("U", (asUser[0] as ChatMessagePart.Text).content)
        assertEquals("R", (asUser[1] as ChatMessagePart.Thinking).content) // isReasoning 判定先于 isUser

        val asAssistant = transform(role = ChatRole.Assistant, parts = parts, scripts = scripts)
        assertEquals("A", (asAssistant[0] as ChatMessagePart.Text).content)
        assertEquals("R", (asAssistant[1] as ChatMessagePart.Thinking).content)
    }

    @Test
    fun `worldInfo and slash placements never run on chat display`() {
        val wi = script(find = "X", replace = "W", placement = listOf(RegexPlacement.WORLD_INFO))
        val slash = script(find = "X", replace = "S", placement = listOf(RegexPlacement.SLASH))
        val out = transform(parts = listOf(ChatMessagePart.Text("X")), scripts = listOf(wi, slash))
        assertEquals("X", singleText(out))
    }

    @Test
    fun `non-text parts pass through untouched`() {
        val tool = ChatMessagePart.Tool("search", "结果X", "{\"q\":\"X\"}")
        val image = ChatMessagePart.Image("file://X")
        val doc = ChatMessagePart.Document("file://X", "X.txt")
        val parts = listOf<ChatMessagePart>(tool, image, doc)
        val out = transform(parts = parts, scripts = listOf(script(find = "X", replace = "Y", placement = bothChat + RegexPlacement.REASONING)))
        assertSame(tool, out[0])
        assertSame(image, out[1])
        assertSame(doc, out[2])
    }

    // ── 深度窗口（ST script.js:1806 最新 = 0；engine.js:362-372 未设守卫）──

    @Test
    fun `depth window uses latest zero and honors unset guards`() {
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("X"))
        val maxZero = script(find = "X", replace = "M", placement = bothChat, maxDepth = 0)
        assertEquals("M", singleText(transform(depth = 0, parts = parts, scripts = listOf(maxZero))))
        assertEquals("X", singleText(transform(depth = 1, parts = parts, scripts = listOf(maxZero))))

        val minOne = script(find = "X", replace = "N", placement = bothChat, minDepth = 1)
        assertEquals("X", singleText(transform(depth = 0, parts = parts, scripts = listOf(minOne))))
        assertEquals("N", singleText(transform(depth = 1, parts = parts, scripts = listOf(minOne))))

        // ST 编辑器「未设」存 -1：minDepth=-1 / maxDepth=-1 皆等价不限深（engine.js:363/:368 守卫）
        val unset = script(find = "X", replace = "U", placement = bothChat, minDepth = -1, maxDepth = -1)
        assertEquals("U", singleText(transform(depth = 999, parts = parts, scripts = listOf(unset))))
    }

    // ── disabled / 串行序 / 空脚本 ──

    @Test
    fun `disabled skipped and scripts apply in list order`() {
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("X"))
        val off = script(name = "off", find = "X", replace = "OFF", placement = bothChat, disabled = true)
        val first = script(name = "1", find = "X", replace = "Y", placement = bothChat)
        val second = script(name = "2", find = "Y", replace = "Z", placement = bothChat)
        // 组装序（助手私有→预设→全局）串行：前条产物喂后条
        assertEquals("Z", singleText(transform(parts = parts, scripts = listOf(off, first, second))))
        // 顺序颠倒则链断：X→Y 后跑，无人再消费 Y
        assertEquals("Y", singleText(transform(parts = parts, scripts = listOf(second, first))))
    }

    @Test
    fun `empty scripts return parts instance as is`() {
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("X"))
        assertSame(parts, transform(parts = parts, scripts = emptyList()))
    }

    @Test
    fun `unchanged content keeps part identity and thinking metadata survives`() {
        val thinking = ChatMessagePart.Thinking("思考X", createdAt = 5L, finishedAt = 9L)
        val noMatch = script(find = "不存在", replace = "Y", placement = listOf(RegexPlacement.REASONING))
        assertSame(thinking, transform(parts = listOf(thinking), scripts = listOf(noMatch)).single())

        val hit = script(find = "X", replace = "Y", placement = listOf(RegexPlacement.REASONING))
        val changed = transform(parts = listOf(thinking), scripts = listOf(hit)).single() as ChatMessagePart.Thinking
        assertEquals("思考Y", changed.content)
        assertEquals(5L, changed.createdAt) // copy 只动 content，流式折叠计时代字段原样
        assertEquals(9L, changed.finishedAt)
    }

    // ── 引擎语义贯通（g 全替换 / 命名组，RegexEngine 既有行为在显示通道可用）──

    @Test
    fun `global flag and named group flow through display channel`() {
        val g = script(find = "/突然|忽然/g", replace = "", placement = bothChat, markdownOnly = true)
        assertEquals(
            "他停步，回头",
            singleText(transform(parts = listOf(ChatMessagePart.Text("他突然停步，忽然回头")), scripts = listOf(g))),
        )
        val named = script(find = "/(?<w>\\w+)/g", replace = "[$<w>]", placement = bothChat)
        assertEquals("[abc] [def]", singleText(transform(parts = listOf(ChatMessagePart.Text("abc def")), scripts = listOf(named))))
    }

    // ── macroEval 钩子（显示端宏上下文，ST engine.js:444/:460 substituteParams）──

    /** 生产同型接线：ChatScreen 持 [DisplayMacroEvaluator] 单实例，update 后作钩子透传。 */
    private fun displayEval(char: String): (String) -> String {
        val ev = DisplayMacroEvaluator()
        ev.update(
            assistantName = char, userName = "用户", persona = "",
            modelName = "model-x", chatId = "chat-1", messages = emptyList(),
        )
        return { ev.eval(it) }
    }

    @Test
    fun `replacement macro folded through display evaluator`() {
        val s = script(find = "X", replace = "[{{char}}]", placement = bothChat)
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("X"))
        assertEquals("[爱丽丝]", singleText(transform(parts = parts, scripts = listOf(s), macroEval = displayEval("爱丽丝"))))
    }

    @Test
    fun `trim entry macro folded through display evaluator`() {
        // trim 作用于**组值**（:438/:461）：条目 '{{newline}}' 经钩子折算为 '\n' 再从组值字面删除
        val s = script(find = "/(a\\nb)/", replace = "[$1]", trim = listOf("{{newline}}"), placement = bothChat)
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("a\nb"))
        assertEquals("[ab]", singleText(transform(parts = parts, scripts = listOf(s), macroEval = displayEval("爱丽丝"))))
    }

    @Test
    fun `null hook keeps replacement template literal`() {
        // 钩子缺席（golden 重放契约 / Preview）= 模板字面保留，不做任何宏求值
        val s = script(find = "X", replace = "[{{char}}]", placement = bothChat)
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("X"))
        assertEquals("[{{char}}]", singleText(transform(parts = parts, scripts = listOf(s))))
    }
}
