package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * `session.config` 快照列（主库 v38，#47）往返保真 + 创建定型契约——形态同 [PromptModeRoundTripTest]。
 *
 * 守两条静默丢失：
 *  1. **映射不漏**：`toColumnString` / `configFromColumn` 一进一出，键值不丢不串（快照是「冻结值集合」，
 *     丢一个键 = 用户拨好的档位悄悄回出厂）；
 *  2. **定型不偏**：[SessionConfig.of] 必须把助手配置**全键**拷入（漏一个键 = 该键走「未落库态」哨兵回退，
 *     助手后改它 = 会话跟着变 = 快照制被静默打穿）。
 * 另钉：null（新聊天未落库）原样往返；坏 JSON 回退 null（行不丢，哨兵口径见 `MappersCodec`）。
 */
class SessionConfigRoundTripTest {

    @Test
    fun `空 config null 往返不丢`() {
        val back = session(config = null).toEntity().toDomain()
        assertNull(back.config)
    }

    @Test
    fun `整包真值往返不丢不串`() {
        val config = fullConfig()
        val back = session(config = config).toEntity().toDomain()
        assertNotNull(back.config)
        val c = back.config!!
        assertEquals(PromptMode.PRESET, c.promptMode)
        assertEquals("tpl-google", c.thinking[ProviderType.Google]?.template)
        assertEquals(listOf("moegirl", "workenv"), c.localTools)
        assertEquals(listOf("mcp1"), c.enabledMcpTools)
        assertEquals("p1", c.presetId)
        assertEquals(false, c.worldBookEnabled)
        assertEquals(listOf("w1", "w2"), c.referencedWorldBookIds)
        assertEquals(false, c.regexEnabled)
        assertEquals(listOf("r1"), c.referencedRegexScriptIds)
        assertEquals("cm1", c.compressModelId)
        assertEquals(75, c.compressTriggerPercent)
        assertEquals(40, c.compressKeepPercent)
        assertEquals(2000, c.compressTargetTokens)
        assertEquals("kb1", c.knowledgeBaseId)
        assertEquals("we1", c.workenvId)
        assertEquals("im1", c.imageModelId)
        assertEquals(0.7f, c.temperature, "采样（温度）也必须进快照列")
        assertEquals(0.9f, c.topP, "采样（Top-p）也必须进快照列")
    }

    @Test
    fun `坏 JSON 回退 null 行不丢`() {
        val entity = session(config = fullConfig()).toEntity().copy(config = "{ 坏的")
        assertNull(entity.toDomain().config)
    }

    /** 同批列防串位：config 在场不挤错 model_id / parent_session_id / 出生锚。 */
    @Test
    fun `同批列一并往返`() {
        val back = session(config = fullConfig()).toEntity().toDomain()
        assertEquals("m1", back.modelId)
        assertEquals(null, back.parentSessionId)
        assertEquals("a1", back.assistantId)
    }

    // ---- 创建定型（SessionConfig.of） ----

    @Test
    fun `of 把助手配置全键拷入定型`() {
        val config = SessionConfig.of(fullAssistant())
        assertEquals(PromptMode.PRESET, config.promptMode)
        assertEquals("tpl-claude", config.thinking[ProviderType.Claude]?.template)
        assertEquals(listOf("moegirl"), config.localTools)
        assertEquals(listOf("mcp1"), config.enabledMcpTools)
        assertEquals("p1", config.presetId)
        assertEquals(false, config.worldBookEnabled)
        assertEquals(listOf("w1"), config.referencedWorldBookIds)
        assertEquals(false, config.regexEnabled)
        assertEquals(listOf("r1"), config.referencedRegexScriptIds)
        assertEquals("cm1", config.compressModelId)
        assertEquals(75, config.compressTriggerPercent)
        assertEquals(40, config.compressKeepPercent)
        assertEquals(2000, config.compressTargetTokens)
        assertEquals("kb1", config.knowledgeBaseId)
        assertEquals("we1", config.workenvId)
        assertEquals("im1", config.imageModelId)
        assertEquals(0.6f, config.temperature, "of() 漏采样 = 会话跟着助手改，快照制被打穿")
        assertEquals(0.95f, config.topP, "of() 漏采样 = 会话跟着助手改，快照制被打穿")
    }

    /** 定型 = 整包拷贝：助手后来的变化与快照无关（冻结语义由拷贝结构保证，B2 的矩阵再钉行为面）。 */
    @Test
    fun `定型后助手再改不影响快照`() {
        val config = SessionConfig.of(fullAssistant())
        val mutated = fullAssistant().copy(promptMode = PromptMode.SIMPLE, presetId = "别的")
        val ignored = SessionConfig.of(mutated)
        assertEquals(PromptMode.PRESET, config.promptMode)
        assertEquals("p1", config.presetId)
        assertEquals(PromptMode.SIMPLE, ignored.promptMode)
        assertEquals("别的", ignored.presetId)
    }

    // ---- 夹具 ----

    private fun fullConfig() = SessionConfig(
        promptMode = PromptMode.PRESET,
        thinking = mapOf(ProviderType.Google to ThinkingConfig(template = "tpl-google", selectedIndex = 1)),
        localTools = listOf("moegirl", "workenv"),
        enabledMcpTools = listOf("mcp1"),
        presetId = "p1",
        worldBookEnabled = false,
        referencedWorldBookIds = listOf("w1", "w2"),
        regexEnabled = false,
        referencedRegexScriptIds = listOf("r1"),
        compressModelId = "cm1",
        compressTriggerPercent = 75,
        compressKeepPercent = 40,
        compressTargetTokens = 2000,
        knowledgeBaseId = "kb1",
        workenvId = "we1",
        imageModelId = "im1",
        temperature = 0.7f,
        topP = 0.9f,
    )

    private fun fullAssistant() = Assistant(
        id = "a1",
        name = "助手甲",
        avatar = "av.png",
        systemPrompt = "你是甲",
        modelId = "m1",
        thinking = mapOf(ProviderType.Claude to ThinkingConfig(template = "tpl-claude", selectedIndex = 2)),
        localTools = listOf("moegirl"),
        enabledMcpTools = listOf("mcp1"),
        presetId = "p1",
        worldBookEnabled = false,
        referencedWorldBookIds = listOf("w1"),
        regexEnabled = false,
        referencedRegexScriptIds = listOf("r1"),
        compressModelId = "cm1",
        compressTriggerPercent = 75,
        compressKeepPercent = 40,
        compressTargetTokens = 2000,
        knowledgeBaseId = "kb1",
        workenvId = "we1",
        imageModelId = "im1",
        promptMode = PromptMode.PRESET,
        temperature = 0.6f,
        topP = 0.95f,
    )

    private fun session(config: SessionConfig?) = ChatSession(
        id = "s1",
        title = "会话甲",
        assistantId = "a1",
        modelId = "m1",
        config = config,
    )
}
