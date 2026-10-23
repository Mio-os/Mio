package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.memory.MemoryPools
import com.mine.minechat.core.domain.prompt.preset.pe
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 记忆宏在**真实组装管线**里的端到端行为（不只测宏引擎）：
 * 预设条目内容写 `{{memory_global}}` 等 ⇒ 组装产物里被替换成池内容；
 * 池为空 ⇒ 该条目按「丢空」被整条剔除（`dropEmpty` 默认 true），不产出空消息。
 *
 * 用简单路线（[PromptSimpleRoute]）验证：它同样走 `macroContextOf` → 最终宏替换，
 * 且不需要预设/世界书夹具，是「宏能拿到池子」的最小可证面。
 * 预设路线的对应断言见 [MemoryMacrosInPresetRouteTest]。
 */
class MemoryMacrosInPipelineTest {

    private fun card() = PipelineCard(
        name = "角色",
        description = "描述",
        firstMes = "开场",
    )

    private fun simpleConfig(pools: MemoryPools) = PipelineConfig(
        cardRequire = listOf("name"),
        userName = "U",
        memoryPools = pools,
    )

    @Test
    fun simpleRouteExpandsMemoryMacro() {
        val pools = MemoryPools(global = "- 用户是后端工程师")
        val result = PromptSimpleRoute.build(
            card = card().withField("system_prompt", "设定如下：\n{{memory_global}}"),
            history = emptyList(),
            config = simpleConfig(pools),
        )
        assertTrue(
            result.messages.any { it.content.contains("- 用户是后端工程师") },
            "记忆池内容应出现在产物中；实际=${result.messages.map { it.content }}",
        )
    }

    @Test
    fun emptyPoolDropsEntryInsteadOfLeakingSyntax() {
        // 空池 ⇒ 宏展开空 ⇒ system_prompt 全空；断言不含宏语法原文
        val result = PromptSimpleRoute.build(
            card = card().withField("system_prompt", "{{memory_global}}"),
            history = emptyList(),
            config = simpleConfig(MemoryPools.EMPTY),
        )
        val all = result.messages.joinToString("") { it.content }
        assertTrue(!all.contains("memory_global"), "不得泄漏宏语法原文；实际=$all")
        // 整条 system 为空 ⇒ 不产 system 消息（buildSimple 的既定语义）
        assertTrue(result.messages.none { it.role == "system" }, "空系统提示不应产出 system 消息")
    }

    @Test
    fun sixPoolsInOrderInsideOneTemplate() {
        // 用户可把三级写进同一条，顺序由用户在预设里摆放决定（引擎不排序）
        val pools = MemoryPools(
            session = "S", assistant = "A", global = "G",
            profileSession = "ps", profileAssistant = "pa", profileGlobal = "pg",
        )
        val result = PromptSimpleRoute.build(
            card = card().withField(
                "system_prompt",
                "{{memory_session}}/{{memory_assistant}}/{{memory_global}}" +
                    "|{{profile_session}}/{{profile_assistant}}/{{profile_global}}",
            ),
            history = emptyList(),
            config = simpleConfig(pools),
        )
        val all = result.messages.joinToString("") { it.content }
        assertTrue(all.contains("S/A/G"), "三级综合记忆应按模板顺序展开；实际=$all")
        assertTrue(all.contains("ps/pa/pg"), "三级画像应按模板顺序展开；实际=$all")
    }

    @Test
    fun memoryMacroAlsoWorksInHistoryMessages() {
        // 宏替换是全文的（不只 system）：用户消息里的宏同样展开
        val pools = MemoryPools(global = "G")
        val result = PromptSimpleRoute.build(
            card = card(),
            history = listOf(PipelineHistoryMessage("user", "看看记忆：{{memory_global}}")),
            config = simpleConfig(pools),
        )
        val all = result.messages.joinToString("") { it.content }
        assertTrue(all.contains("看看记忆：G"), "历史消息里的宏也应展开；实际=$all")
    }
}

/**
 * 预设路线里的记忆宏（PRESET 模式 = 用户走的主路线）：
 * 预设条目 content 含 `{{memory_global}}` ⇒ 展开后进产物；条目 role 由预设决定（system/user/assistant）。
 */
class MemoryMacrosInPresetRouteTest {

    private fun card() = PipelineCard(name = "角色", description = "描述", firstMes = "开场")

    private fun presetWith(vararg entries: PresetEntry) =
        TavernPreset(id = "p1", name = "测试预设", entries = entries.toList())

    private fun config(pools: MemoryPools) = PipelineConfig(
        cardRequire = listOf("name"),
        userName = "U",
        memoryPools = pools,
    )

    @Test
    fun presetEntryExpandsMemoryMacro() {
        val preset = presetWith(
            pe(0, "main", "主提示"),
            pe(1, "mem", "## 记忆\n{{memory_global}}"),
        )
        val result = PromptBuilder.build(
            card = card(),
            preset = preset,
            history = emptyList(),
            config = config(MemoryPools(global = "- 不吃香菜")),
        )
        assertTrue(
            result.messages.any { it.content.contains("- 不吃香菜") },
            "预设条目里的记忆宏应展开；实际=${result.messages.map { it.content }}",
        )
    }

    @Test
    fun memoryEntryRoleIsPresetControlled() {
        // 用户可把记忆块设成 user 消息（本方案的核心卖点：注入位置/角色由预设决定）
        val preset = presetWith(
            pe(0, "main", "主提示"),
            pe(1, "mem", "{{memory_global}}", role = "user"),
        )
        val result = PromptBuilder.build(
            card = card(),
            preset = preset,
            history = emptyList(),
            config = config(MemoryPools(global = "记忆内容")),
        )
        val memMsg = result.messages.firstOrNull { it.content.contains("记忆内容") }
        assertEquals("user", memMsg?.role, "记忆块的角色应由预设条目 role 决定")
    }

    @Test
    fun emptyPoolPresetEntryDropped() {
        val preset = presetWith(
            pe(0, "main", "主提示"),
            pe(1, "mem", "{{memory_global}}"),
        )
        val result = PromptBuilder.build(
            card = card(),
            preset = preset,
            history = emptyList(),
            config = config(MemoryPools.EMPTY),
        )
        val all = result.messages.joinToString("") { it.content }
        assertTrue(!all.contains("memory_global"), "空池不得泄漏宏语法；实际=$all")
    }
}
