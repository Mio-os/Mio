package com.mine.minechat.core.domain.prompt.macro

import com.mine.minechat.core.domain.prompt.memory.MemoryPools
import kotlin.test.Test
import kotlin.test.assertEquals

// 技能目录宏（{{skill}}，MineChat 原生扩展 #72 M6 L1）单测：池子 → 动态宏 → 宏展开全链路契约；
// 目录内容装配归 SkillCatalogBuilder（suspend 侧预取），此处只锁宏引擎消费端。
class SkillMacrosTest {

    private fun resolver(catalog: String = "", pools: MemoryPools = MemoryPools.EMPTY) = TavernMacroResolver(
        context = MacroContext(user = "U", char = "C", skillCatalog = catalog, memoryPools = pools),
    )

    @Test
    fun skillMacroExpandsCatalog() {
        val catalog = "· 写作风格：统一行文\n· excel：公式排错"
        val r = resolver(catalog)
        assertEquals(catalog, r.apply("{{skill}}"))
    }

    @Test
    fun macroNameCaseInsensitive() {
        val r = resolver("· a：描述")
        assertEquals("· a：描述", r.apply("{{SKILL}}"))
        assertEquals("· a：描述", r.apply("{{Skill}}"))
    }

    @Test
    fun emptyCatalogExpandsToEmptyString() {
        // 关键：注册了宏 ⇒ 不会保留 {{skill}} 原文（与未注册宏的语义相反）；不泄漏宏语法
        val r = resolver("")
        assertEquals("", r.apply("{{skill}}"))
        assertEquals("A--B", r.apply("A-{{skill}}-B"))
    }

    @Test
    fun coexistWithMemoryAndInputMacros() {
        // {{skill}} 加入 dynamicMacros 后不得与 {{input}}/记忆六宏互踩
        val r = resolver("· s：描述", MemoryPools(global = "全局综合"))
        r.context.input = "用户输入"
        assertEquals("用户输入/全局综合/· s：描述", r.apply("{{input}}/{{memory_global}}/{{skill}}"))
    }

    @Test
    fun multilineCatalogPreserved() {
        val multiline = "· a：一行\n· b：两行"
        assertEquals(multiline, resolver(multiline).apply("{{skill}}"))
    }
}
