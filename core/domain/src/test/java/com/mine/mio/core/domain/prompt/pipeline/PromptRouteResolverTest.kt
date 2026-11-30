package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.model.Assistant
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
    fun `config 在场原样返回不与助手合并`() {
        val config = SessionConfig(presetId = "p1")
        val assistant = assistant(presetId = "别的")
        assertSame(config, PromptRouteResolver.effectiveConfig(config, assistant))
    }

    @Test
    fun `null 哨兵回退助手当前值定型一次`() {
        val assistant = assistant(presetId = "p1")
        val fallback = PromptRouteResolver.effectiveConfig(null, assistant)
        assertEquals("p1", fallback.presetId)
    }

    // 哨兵回退 = 定型快照：助手后续变化不影响回退产物。
    @Test
    fun `哨兵回退产物与助手后续变化无关`() {
        val assistant = assistant(presetId = "p1")
        val fallback = PromptRouteResolver.effectiveConfig(null, assistant)
        val mutated = assistant.copy(presetId = "p2")
        assertEquals("p2", PromptRouteResolver.effectiveConfig(null, mutated).presetId)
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
    fun `config 空串默认返回 null 进入标准 Agent 模式`() = runBlocking {
        val p = PromptRouteResolver.resolvePreset(configPresetId = "", lookup = { null })
        assertNull(p)
    }

    @Test
    fun `config 悬空默认返回 null 不强行回退内置预设`() = runBlocking {
        val p = PromptRouteResolver.resolvePreset(configPresetId = "ghost", lookup = { null })
        assertNull(p)
    }

    @Test
    fun `显式提供 builtin 回退时才落 BUILTIN`() = runBlocking {
        val p = resolve(store = emptyMap(), configPresetId = "", builtin = preset("b"))
        assertEquals(PromptRouteResolver.PayloadSource.BUILTIN, p?.source)
        assertEquals("b", p?.preset?.id)
    }

    @Test
    fun `内置也缺失时得空`() = runBlocking {
        val p = resolve(store = emptyMap(), configPresetId = "", builtin = null)
        assertNull(p)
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

    private fun assistant(presetId: String) = Assistant(
        id = "a1",
        name = "助手甲",
        avatar = "",
        modelId = "m1",
        presetId = presetId,
    )
}