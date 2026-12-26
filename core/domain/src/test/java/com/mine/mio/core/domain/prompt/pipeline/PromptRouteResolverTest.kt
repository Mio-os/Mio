package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

// PromptRouteResolver 矩阵单测：生效配置零引用（null 哨兵回退定型一次）、载荷两层（CONFIG/BUILTIN/空）。
class PromptRouteResolverTest {

    private fun preset(id: String) = TavernPreset(id = id, name = id)

    // ---- effectiveConfig：零引用与哨兵回退 ----

    @Test
    fun `config 在场原样返回不与兜底合并`() {
        val config = SessionConfig(presetId = "p1")
        assertSame(config, PromptRouteResolver.effectiveConfig(config, SessionConfig(presetId = "别的")))
    }

    @Test
    fun `null 哨兵回退全局兜底`() {
        val fallback = PromptRouteResolver.effectiveConfig(null, SessionConfig(presetId = "p1"))
        assertEquals("p1", fallback.presetId)
    }

    @Test
    fun `null 无兜底回退默认配置并绑定内置默认预设`() {
        val fallback = PromptRouteResolver.effectiveConfig(null)
        assertEquals(BUILTIN_PRESET_ID, fallback.presetId)
    }

    // ---- resolvePreset：两层 ----

    @Test
    fun `config 绑定命中取 CONFIG`() = runBlocking {
        val p = resolve(store = mapOf("p1" to preset("p1")), configPresetId = "p1", builtin = preset("b"))
        assertEquals(PromptRouteResolver.PayloadSource.CONFIG, p.source)
        assertEquals("p1", p.preset.id)
    }

    @Test
    fun `config 空串回落 BUILTIN 默认显式预设`() = runBlocking {
        val p = PromptRouteResolver.resolvePreset(configPresetId = "", lookup = { null })
        assertEquals(PromptRouteResolver.PayloadSource.BUILTIN, p.source)
    }

    @Test
    fun `config 悬空回落 BUILTIN 默认显式预设`() = runBlocking {
        val p = PromptRouteResolver.resolvePreset(configPresetId = "ghost", lookup = { null })
        assertEquals(PromptRouteResolver.PayloadSource.BUILTIN, p.source)
    }

    @Test
    fun `显式提供 builtin 时落给定内置预设`() = runBlocking {
        val p = resolve(store = emptyMap(), configPresetId = "", builtin = preset("b"))
        assertEquals(PromptRouteResolver.PayloadSource.BUILTIN, p.source)
        assertEquals("b", p.preset.id)
    }

    // ---- 夹具 ----

    private suspend fun resolve(
        store: Map<String, TavernPreset>,
        configPresetId: String,
        builtin: TavernPreset,
    ): PromptRouteResolver.Payload = PromptRouteResolver.resolvePreset(
        configPresetId = configPresetId,
        lookup = { store[it] },
        builtin = { builtin },
    )
}