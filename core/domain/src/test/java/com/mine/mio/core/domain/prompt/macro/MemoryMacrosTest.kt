package com.mine.mio.core.domain.prompt.macro

import com.mine.mio.core.domain.prompt.memory.MemoryPools
import kotlin.test.Test
import kotlin.test.assertEquals

// 记忆注入六宏（Mio 原生扩展）单测：池子 → 动态宏 → 宏展开全链路契约；
// 池子内容装配归 MemoryPoolBuilder（core:memory），此处只锁宏引擎消费端。
class MemoryMacrosTest {

    private fun resolver(pools: MemoryPools = MemoryPools.EMPTY) = TavernMacroResolver(
        context = MacroContext(user = "U", char = "C", memoryPools = pools),
    )

    private val pools = MemoryPools(
        session = "会话综合",
        workspace = "工作区综合",
        global = "全局综合",
        profileSession = "会话画像",
        profileWorkspace = "工作区画像",
        profileGlobal = "全局画像",
    )

    @Test
    fun sixMacrosExpandFromPools() {
        val r = resolver(pools)
        assertEquals("会话综合", r.apply("{{memory_session}}"))
        assertEquals("工作区综合", r.apply("{{memory_workspace}}"))
        assertEquals("工作区综合", r.apply("{{memory_assistant}}"))
        assertEquals("全局综合", r.apply("{{memory_global}}"))
        assertEquals("会话画像", r.apply("{{profile_session}}"))
        assertEquals("工作区画像", r.apply("{{profile_workspace}}"))
        assertEquals("工作区画像", r.apply("{{profile_assistant}}"))
        assertEquals("全局画像", r.apply("{{profile_global}}"))
    }

    @Test
    fun camelCaseAliasesWork() {
        val r = resolver(pools)
        assertEquals("会话综合", r.apply("{{memorySession}}"))
        assertEquals("工作区综合", r.apply("{{memoryWorkspace}}"))
        assertEquals("工作区综合", r.apply("{{memoryAssistant}}"))
        assertEquals("全局综合", r.apply("{{memoryGlobal}}"))
        assertEquals("会话画像", r.apply("{{profileSession}}"))
        assertEquals("工作区画像", r.apply("{{profileWorkspace}}"))
        assertEquals("工作区画像", r.apply("{{profileAssistant}}"))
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
            "{{memory_session}}|{{memory_workspace}}|{{memory_global}}|" +
                "{{profile_session}}|{{profile_workspace}}|{{profile_global}}",
        )
        assertEquals("会话综合|工作区综合|全局综合|会话画像|工作区画像|全局画像", out)
    }
}
