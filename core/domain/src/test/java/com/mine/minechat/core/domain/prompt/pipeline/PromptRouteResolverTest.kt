package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/**
 * [PromptRouteResolver] 矩阵单测（#47 快照制重写；方案 D2/D8）。
 *
 * 钉的契约：
 *  1. **生效配置零引用**：会话 config 在场 = 原样返回（assertSame——不重定型、不与助手行合并）；
 *     null（新聊天未落库 / 坏 JSON 哨兵）= `SessionConfig.of(助手当前值)` 定型回退一次；
 *  2. **载荷两层**：config 绑定可解析 → CONFIG；空/悬空 → 内置默认预设 → BUILTIN；
 *     内置也缺失（工程事故）⇒ 空注入 null，**绝不静默换别的默认值**；
 *  3. 生效模式 = config.promptMode 直取（SIMPLE = 永久默认 = 保险丝）。
 */
class PromptRouteResolverTest {

    private fun preset(id: String) = TavernPreset(id = id, name = id)

    // ---- effectiveConfig：零引用与哨兵回退 ----

    @Test
    fun `config 在场原样返回不与助手合并`() {
        val config = SessionConfig(promptMode = PromptMode.PRESET, presetId = "p1")
        val assistant = assistant(presetId = "别的", mode = PromptMode.SIMPLE)
        assertSame(config, PromptRouteResolver.effectiveConfig(config, assistant))
    }

    @Test
    fun `null 哨兵回退助手当前值定型一次`() {
        val assistant = assistant(presetId = "p1", mode = PromptMode.PRESET)
        val fallback = PromptRouteResolver.effectiveConfig(null, assistant)
        assertEquals(PromptMode.PRESET, fallback.promptMode)
        assertEquals("p1", fallback.presetId)
    }

    /** 哨兵回退 = 定型快照：助手后来再改，回退产物不变（拷贝语义，防活继承后门）。 */
    @Test
    fun `哨兵回退产物与助手后续变化无关`() {
        val assistant = assistant(presetId = "p1", mode = PromptMode.PRESET)
        val fallback = PromptRouteResolver.effectiveConfig(null, assistant)
        val mutated = assistant.copy(promptMode = PromptMode.SIMPLE, presetId = "p2")
        assertEquals(PromptMode.SIMPLE, PromptRouteResolver.effectiveConfig(null, mutated).promptMode)
        assertEquals(PromptMode.PRESET, fallback.promptMode)
        assertEquals("p1", fallback.presetId)
    }

    // ---- resolvePreset：两层 ----

    @Test
    fun `config 绑定命中取 CONFIG`() = runBlocking {
        val p = resolve(store = mapOf("p1" to preset("p1")), configPresetId = "p1", builtin = null)
        assertEquals(PromptRouteResolver.PayloadSource.CONFIG, p?.source)
        assertEquals("p1", p?.preset?.id)
    }

    @Test
    fun `config 空串回落内置 BUILTIN`() = runBlocking {
        val p = resolve(store = emptyMap(), configPresetId = "", builtin = preset("b"))
        assertEquals(PromptRouteResolver.PayloadSource.BUILTIN, p?.source)
        assertEquals("b", p?.preset?.id)
    }

    @Test
    fun `config 悬空下沉内置不报错`() = runBlocking {
        // 快照绑定的预设已被删除（库中查不到）⇒ 视为未绑定，下沉内置
        val p = resolve(store = emptyMap(), configPresetId = "ghost", builtin = preset("b"))
        assertEquals(PromptRouteResolver.PayloadSource.BUILTIN, p?.source)
    }

    @Test
    fun `内置也缺失工程事故得空注入`() = runBlocking {
        val p = resolve(store = emptyMap(), configPresetId = "", builtin = null)
        assertNull(p)
    }

    // ---- modeOf ----

    @Test
    fun `生效模式直取 config 键`() {
        assertEquals(PromptMode.PRESET, PromptRouteResolver.modeOf(SessionConfig(promptMode = PromptMode.PRESET)))
        assertEquals(PromptMode.SIMPLE, PromptRouteResolver.modeOf(SessionConfig(promptMode = PromptMode.SIMPLE)))
    }

    // ---- 夹具 ----

    private suspend fun resolve(
        store: Map<String, TavernPreset>,
        configPresetId: String,
        builtin: TavernPreset?,
    ): PromptRouteResolver.Payload? = PromptRouteResolver.resolvePreset(
        configPresetId = configPresetId,
        lookup = { store[it] },
        builtin = { builtin },
    )

    private fun assistant(presetId: String, mode: PromptMode) = Assistant(
        id = "a1",
        name = "助手甲",
        avatar = "",
        systemPrompt = "你是甲",
        modelId = "m1",
        promptMode = mode,
        presetId = presetId,
    )
}
