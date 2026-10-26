package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.OPENAI_THINKING_LEVELS
import com.mine.minechat.core.model.OPENAI_THINKING_TEMPLATE
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.ThinkingLevel
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.forType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/**
 * 会话快照写入尺子（2026-10-26 修复「助手停在哪一档、哪一档在会话里就点不动」）：
 *  - 思考档位 / 压缩双值的**同值判据、clamp 档位表、写回基座**全部只认传入的那一份 config；
 *  - 尺子的签名里根本没有助手这一侧 ⇒ 结构上不可能再拿助手出厂值当对照（事故的第二实例同此）。
 *
 * 事故复现口径：默认助手 OpenAI 思考停在「中」（selectedIndex = 2），会话快照创建即拷贝同值；
 * 在面板点「中」时旧代码用助手 cfg 判「没变化」⇒ 直接早退，中档成为死键（只能 关闭/低/高）。
 */
class SessionConfigWritesTest {

    private fun openAi(index: Int) = mapOf(ProviderType.OpenAI to ThinkingConfig(selectedIndex = index))

    @Test
    fun `会话选中低时点中必须切回中 同值判据只看快照`() {
        val session = SessionConfig(thinking = openAi(1))

        val next = session.withThinkingLevel(ProviderType.OpenAI, 2)

        assertEquals(2, next.thinking.getValue(ProviderType.OpenAI).selectedIndex)
    }

    @Test
    fun `切档只动选中位 模板与档位表保持快照那份`() {
        val customLevels = OPENAI_THINKING_LEVELS + ThinkingLevel("自定义", "ultra")
        val session = SessionConfig(
            thinking = mapOf(
                ProviderType.OpenAI to ThinkingConfig(
                    // 非默认模板（与协议默认不同 ⇒ 助手那份一旦被误当基座就会把这里顶掉）
                    template = "{\"reasoning_effort\": \$think}",
                    levels = customLevels,
                    selectedIndex = 0,
                ),
            ),
        )

        val next = session.withThinkingLevel(ProviderType.OpenAI, 4).thinking.getValue(ProviderType.OpenAI)

        assertEquals(4, next.selectedIndex, "clamp 上限必须用快照自己的档位表（第 5 档可达）")
        assertEquals(customLevels, next.levels, "档位表不得被助手那份顶掉")
        assertEquals("{\"reasoning_effort\": \$think}", next.template, "模板不得被助手那份顶掉")
    }

    @Test
    fun `被删成更短的档位表时越界索引按快照表 clamp`() {
        val session = SessionConfig(thinking = openAi(0))

        assertEquals(3, session.withThinkingLevel(ProviderType.OpenAI, 9).thinking.getValue(ProviderType.OpenAI).selectedIndex)
    }

    @Test
    fun `同值直切原样返回同一实例 仓库据此零落库`() {
        val session = SessionConfig(thinking = openAi(2))

        assertSame(session, session.withThinkingLevel(ProviderType.OpenAI, 2))
    }

    @Test
    fun `缺该协议配置时按协议默认档位表写入`() {
        val session = SessionConfig()

        val next = session.withThinkingLevel(ProviderType.OpenAI, 3).thinking.getValue(ProviderType.OpenAI)

        assertEquals(OPENAI_THINKING_LEVELS, next.levels)
        assertEquals(OPENAI_THINKING_TEMPLATE, next.template)
        assertEquals(3, next.selectedIndex)
    }

    @Test
    fun `压缩两值等于助手出厂值但不同于快照时照写`() {
        // 第二死值实例：旧代码拿助手出厂值早退 ⇒ 会话改走后再改回助手那组值会被吞
        val session = SessionConfig(compressTargetTokens = 1200, compressKeepPercent = 50)

        val next = session.withCompressParams(800, 30)

        assertEquals(800, next.compressTargetTokens)
        assertEquals(30, next.compressKeepPercent)
    }

    @Test
    fun `压缩只改一项时另一项保留`() {
        val session = SessionConfig(compressTargetTokens = 1200, compressKeepPercent = 50)

        val next = session.withCompressParams(800, 50)

        assertEquals(800, next.compressTargetTokens)
        assertEquals(50, next.compressKeepPercent)
    }

    @Test
    fun `压缩两值都与快照相同则原样返回同一实例`() {
        val session = SessionConfig(compressTargetTokens = 800, compressKeepPercent = 30)

        assertSame(session, session.withCompressParams(800, 30))
    }

    @Test
    fun `采样按快照写入且只动这两键`() {
        val session = SessionConfig(thinking = openAi(2), temperature = 1.0f, topP = 1.0f)

        val next = session.withSampling(0.6f, 0.9f)

        assertEquals(0.6f, next.temperature)
        assertEquals(0.9f, next.topP)
        assertEquals(2, next.thinking.getValue(ProviderType.OpenAI).selectedIndex, "同一次写入不得动别的键")
    }

    @Test
    fun `采样同值原实例返回而关闭是显式值`() {
        val off = SessionConfig()
        assertSame(off, off.withSampling(null, null), "两值都关着且仍传 null ⇒ 零变化")

        // 「关闭」= 写回 null，不许因为「助手是 0.7」就回退成助手值（快照说了算）
        val on = SessionConfig(temperature = 0.7f, topP = 0.9f)
        val closed = on.withSampling(null, null)
        assertEquals(null, closed.temperature)
        assertEquals(null, closed.topP)
    }

    // ---- 思考整包（详情页：模板 / 档位表 / 选中位一次交回） ----

    @Test
    fun `思考整包写入一次落三键且只动当前协议那一份`() {
        val other = ThinkingConfig(template = "{\"keep\": \$think}", selectedIndex = 0)
        val session = SessionConfig(
            thinking = mapOf(
                ProviderType.OpenAI to ThinkingConfig(selectedIndex = 1),
                ProviderType.Google to other,
            ),
        )
        val next = ThinkingConfig(
            template = "{\"reasoning_effort\": \$think, \"x\": 1}",
            levels = OPENAI_THINKING_LEVELS + ThinkingLevel("自定义", "ultra"),
            selectedIndex = 4,
        )

        val written = session.withThinkingConfig(ProviderType.OpenAI, next)

        assertEquals(next, written.thinking.getValue(ProviderType.OpenAI))
        assertSame(other, written.thinking.getValue(ProviderType.Google), "别的协议那一份必须原样不动")
    }

    @Test
    fun `思考整包同值原实例返回`() {
        val cfg = ThinkingConfig(selectedIndex = 2)
        val session = SessionConfig(thinking = mapOf(ProviderType.OpenAI to cfg))

        assertSame(session, session.withThinkingConfig(ProviderType.OpenAI, cfg.copy()))
    }

    @Test
    fun `思考整包缺该协议配置时 写默认零变化 写非默认落键`() {
        val session = SessionConfig()

        // 缺键 = 跟随协议默认 ⇒ 把默认原样写回是零变化（少一次无效落库，且不让默认冻进快照）
        assertSame(session, session.withThinkingConfig(ProviderType.Claude, ProviderType.Claude.defaultThinking()))

        val custom = ProviderType.Claude.defaultThinking().copy(selectedIndex = 3)
        val written = session.withThinkingConfig(ProviderType.Claude, custom)
        assertEquals(custom, written.thinking.forType(ProviderType.Claude))
    }

    @Test
    fun `新聊天态整包写助手出厂值 等于协议默认则摘键`() {
        // 先落一份非默认，再写回默认 ⇒ 键必须被摘掉（不把默认烧进助手行）
        val custom = ProviderType.OpenAI.defaultThinking().copy(template = "{\"custom\": \$think}")
        val burned = emptyMap<ProviderType, ThinkingConfig>().withThinkingConfig(ProviderType.OpenAI, custom)
        assertEquals(custom, burned.getValue(ProviderType.OpenAI))

        val reset = burned.withThinkingConfig(ProviderType.OpenAI, ProviderType.OpenAI.defaultThinking())
        assertEquals(null, reset[ProviderType.OpenAI], "等于默认 ⇒ 摘键")
    }

    @Test
    fun `新聊天态整包同值原实例返回`() {
        val map = mapOf(ProviderType.OpenAI to ThinkingConfig(selectedIndex = 2))

        assertSame(map, map.withThinkingConfig(ProviderType.OpenAI, ThinkingConfig(selectedIndex = 2)))
    }
}
