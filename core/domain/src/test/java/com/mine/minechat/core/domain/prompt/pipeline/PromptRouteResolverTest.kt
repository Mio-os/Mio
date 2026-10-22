package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * [PromptRouteResolver] 矩阵单测（B2；方案 §3.2 矩阵 + §3.6 四组合的解析半边）。
 *
 * 钉的契约：
 *  1. 生效模式 = 会话覆盖 → 助手 → SIMPLE（助手列默认已兜，这里只钉合并序）；
 *  2. PRESET 载荷三层下沉 + **悬空 = 该层视为未绑定继续下沉**（不报错、不静默改模式）；
 *  3. 内置缺失（工程事故）⇒ 空注入（null），**绝不静默换成别的默认值**。
 *
 * 本模块无 Android/Room 依赖，查库经注入 lambda（假内存表）；路线在管线里的接线（B3）不在此面。
 */
class PromptRouteResolverTest {

    private fun preset(id: String) = TavernPreset(id = id, name = id)

    // ---- effectiveMode ----

    @Test
    fun `会话未覆盖继承助手`() {
        assertEquals(PromptMode.PRESET, PromptRouteResolver.effectiveMode(null, PromptMode.PRESET))
        assertEquals(PromptMode.SIMPLE, PromptRouteResolver.effectiveMode(null, PromptMode.SIMPLE))
    }

    @Test
    fun `会话覆盖压过助手`() {
        assertEquals(PromptMode.SIMPLE, PromptRouteResolver.effectiveMode(PromptMode.SIMPLE, PromptMode.PRESET))
        assertEquals(PromptMode.PRESET, PromptRouteResolver.effectiveMode(PromptMode.PRESET, PromptMode.SIMPLE))
    }

    // ---- resolvePayload：三层下沉 ----

    /** 四组合之「PRESET + 自定义」端到端形状：会话真绑 + 助手也绑 → 就近会话赢。 */
    @Test
    fun `会话绑定命中取 SESSION 且就近压助手`() = runBlocking {
        val p = resolve(mapOf("sp" to preset("sp"), "ap" to preset("ap")), session = "sp", assistant = "ap")
        assertEquals(PromptRouteResolver.PayloadSource.SESSION, p?.source)
        assertEquals("sp", p?.preset?.id)
    }

    @Test
    fun `会话未绑下沉助手取 ASSISTANT`() = runBlocking {
        val p = resolve(mapOf("ap" to preset("ap")), session = null, assistant = "ap")
        assertEquals(PromptRouteResolver.PayloadSource.ASSISTANT, p?.source)
        assertEquals("ap", p?.preset?.id)
    }

    @Test
    fun `会话悬空下沉助手不报错`() = runBlocking {
        // 会话绑了已被删除的预设（库中查不到）⇒ 视为未绑定继续下沉到助手
        val p = resolve(mapOf("ap" to preset("ap")), session = "ghost", assistant = "ap")
        assertEquals(PromptRouteResolver.PayloadSource.ASSISTANT, p?.source)
        assertEquals("ap", p?.preset?.id)
    }

    @Test
    fun `助手悬空下沉内置取 BUILTIN`() = runBlocking {
        val p = resolve(emptyMap(), session = null, assistant = "ghost", builtin = preset("b"))
        assertEquals(PromptRouteResolver.PayloadSource.BUILTIN, p?.source)
        assertEquals("b", p?.preset?.id)
    }

    @Test
    fun `全空回落内置 BUILTIN`() = runBlocking {
        val p = resolve(emptyMap(), session = null, assistant = "", builtin = preset("b"))
        assertEquals(PromptRouteResolver.PayloadSource.BUILTIN, p?.source)
    }

    @Test
    fun `内置也缺失工程事故得空注入`() = runBlocking {
        val p = resolve(emptyMap(), session = null, assistant = "", builtin = null)
        assertNull(p)
    }

    @Test
    fun `会话空串视同未绑`() = runBlocking {
        // 空串 = 「未显式绑定」既有语义（映射层 ifBlank{null}），不得当悬空处理也不得报错
        val p = resolve(mapOf("ap" to preset("ap")), session = "", assistant = "ap")
        assertEquals(PromptRouteResolver.PayloadSource.ASSISTANT, p?.source)
    }

    // ---- 夹具 ----

    /** 内存假库：[store] = id→预设表；[builtin] 缺省 null（工程事故形态），需要时显式传。 */
    private suspend fun resolve(
        store: Map<String, TavernPreset>,
        session: String?,
        assistant: String,
        builtin: TavernPreset? = null,
    ): PromptRouteResolver.Payload? = PromptRouteResolver.resolvePayload(
        sessionPresetId = session,
        assistantPresetId = assistant,
        lookup = { store[it] },
        builtin = { builtin },
    )
}
