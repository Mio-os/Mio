package com.mine.minechat.core.domain.prompt.macro

import com.mine.minechat.core.domain.prompt.memory.MemoryPools
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 记忆注入六宏（MineChat 原生扩展，非 ST 四件套）—— 断言「池子 → 动态宏 → 宏展开」全链路：
 * 6 个宏名（+ camelCase 别名）都能取到对应池；未注入池时展开为空串而非保留宏原文；
 * 空池 = 空串；大小写不敏感；与既有 `{{input}}` 动态宏共存不互踩。
 *
 * 池子的**内容装配**（查库/排序/拼接）不在本测范围——那是 `MemoryPoolBuilder` 的职责，
 * 见 `core:memory`。这里只锁宏引擎消费端契约。
 */
class MemoryMacrosTest {

    private fun resolver(pools: MemoryPools = MemoryPools.EMPTY) = TavernMacroResolver(
        context = MacroContext(user = "U", char = "C", memoryPools = pools),
    )

    private val pools = MemoryPools(
        session = "会话综合",
        assistant = "助手综合",
        global = "全局综合",
        profileSession = "会话画像",
        profileAssistant = "助手画像",
        profileGlobal = "全局画像",
    )

    @Test
    fun sixMacrosExpandFromPools() {
        val r = resolver(pools)
        assertEquals("会话综合", r.apply("{{memory_session}}"))
        assertEquals("助手综合", r.apply("{{memory_assistant}}"))
        assertEquals("全局综合", r.apply("{{memory_global}}"))
        assertEquals("会话画像", r.apply("{{profile_session}}"))
        assertEquals("助手画像", r.apply("{{profile_assistant}}"))
        assertEquals("全局画像", r.apply("{{profile_global}}"))
    }

    @Test
    fun camelCaseAliasesWork() {
        val r = resolver(pools)
        assertEquals("会话综合", r.apply("{{memorySession}}"))
        assertEquals("助手综合", r.apply("{{memoryAssistant}}"))
        assertEquals("全局综合", r.apply("{{memoryGlobal}}"))
        assertEquals("会话画像", r.apply("{{profileSession}}"))
        assertEquals("助手画像", r.apply("{{profileAssistant}}"))
        assertEquals("全局画像", r.apply("{{profileGlobal}}"))
    }

    @Test
    fun macroNameCaseInsensitive() {
        val r = resolver(pools)
        assertEquals("全局综合", r.apply("{{MEMORY_GLOBAL}}"))
        assertEquals("全局画像", r.apply("{{Profile_Global}}"))
    }

    @Test
    fun emptyPoolsExpandToEmptyString() {
        // 关键：注册了宏 ⇒ 不会保留 {{memory_global}} 原文（与未注册宏的语义相反）
        val r = resolver(MemoryPools.EMPTY)
        assertEquals("", r.apply("{{memory_global}}"))
        assertEquals("", r.apply("{{profile_session}}"))
        // 前后文照常拼接
        assertEquals("A--B", r.apply("A-{{memory_global}}-B"))
    }

    @Test
    fun emptyPoolDoesNotLeakMacroSyntax() {
        val r = resolver(MemoryPools.EMPTY)
        val out = r.apply("前{{memory_assistant}}后")
        assertEquals("前后", out)
    }

    @Test
    fun coexistWithInputDynamicMacro() {
        // {{input}} 是既有动态宏；六宏加入 dynamicMacros 后不得互踩
        val r = resolver(pools)
        r.context.input = "用户输入"
        assertEquals("用户输入/全局综合", r.apply("{{input}}/{{memory_global}}"))
    }

    @Test
    fun multilinePoolPreserved() {
        val multiline = MemoryPools(global = "- 不吃香菜\n- 喜欢川菜")
        val r = resolver(multiline)
        assertEquals("- 不吃香菜\n- 喜欢川菜", r.apply("{{memory_global}}"))
    }

    @Test
    fun allSixInOneTemplate() {
        val r = resolver(pools)
        val out = r.apply(
            "{{memory_session}}|{{memory_assistant}}|{{memory_global}}|" +
                "{{profile_session}}|{{profile_assistant}}|{{profile_global}}",
        )
        assertEquals("会话综合|助手综合|全局综合|会话画像|助手画像|全局画像", out)
    }
}
