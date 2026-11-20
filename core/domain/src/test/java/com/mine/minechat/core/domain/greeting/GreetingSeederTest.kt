package com.mine.minechat.core.domain.greeting

import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.EffectSettings
import com.mine.minechat.core.model.FontSettings
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.PreferenceSettings
import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.ThemeSettings
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// GreetingSeeder 懒播种域规则测试：候选裁决、宏解析、落库守卫、错配重解析、正常播种落库。
// fake 两接口只做最小实现（未触达成员 TODO() 触达即抛）。
class GreetingSeederTest {

    // 只实现 userProfile（冷流计数取次）；其余成员本测试不触达。
    private class FakeSettingsRepo(private val profile: UserProfile) : SettingsRepository {
        var profileFetches = 0
        override val userProfile: Flow<UserProfile> = flow { profileFetches++; emit(profile) }
        override fun userProfileSnapshot(): UserProfile = profile
        override val themeSettings: Flow<ThemeSettings> get() = TODO()
        override fun themeSettingsSnapshot(): ThemeSettings = TODO()
        override val effectSettings: Flow<EffectSettings> get() = TODO()
        override fun effectSettingsSnapshot(): EffectSettings = TODO()
        override val preferenceSettings: Flow<PreferenceSettings> get() = TODO()
        override fun preferenceSettingsSnapshot(): PreferenceSettings = TODO()
        override val fontSettings: Flow<FontSettings> get() = TODO()
        override val crashAutoLogEnabled: Flow<Boolean> get() = TODO()
        override suspend fun setColorMode(mode: ColorMode): Unit = TODO()
        override suspend fun setThemeId(id: String): Unit = TODO()
        override suspend fun setDynamicColor(enabled: Boolean): Unit = TODO()
        override suspend fun createCustomTheme(theme: CustomTheme): Unit = TODO()
        override suspend fun updateCustomTheme(theme: CustomTheme): Boolean = TODO()
        override suspend fun deleteCustomTheme(id: String): Unit = TODO()
        override suspend fun setMessageAnimation(enabled: Boolean): Unit = TODO()
        override suspend fun setGlassBlur(enabled: Boolean): Unit = TODO()
        override suspend fun setSidebarMode(mode: SidebarMode): Unit = TODO()
        override suspend fun setChatHeaderStyle(style: ChatHeaderStyle): Unit = TODO()
        override suspend fun setScrollBounce(enabled: Boolean): Unit = TODO()
        override suspend fun setAvatarSurge(enabled: Boolean): Unit = TODO()
        override suspend fun setMarkdown(enabled: Boolean): Unit = TODO()
        override suspend fun setLatex(enabled: Boolean): Unit = TODO()
        override suspend fun setMermaid(enabled: Boolean): Unit = TODO()
        override suspend fun setHtml(enabled: Boolean): Unit = TODO()
        override suspend fun setAutoScroll(enabled: Boolean): Unit = TODO()
        override suspend fun setHaptic(enabled: Boolean): Unit = TODO()
        override suspend fun setNavButton(enabled: Boolean): Unit = TODO()
        override suspend fun setRestoreLastSession(enabled: Boolean): Unit = TODO()
        override suspend fun setUserAvatar(enabled: Boolean): Unit = TODO()
        override suspend fun setMessageBubble(enabled: Boolean): Unit = TODO()
        override suspend fun setAssistantHeader(display: AssistantHeaderDisplay): Unit = TODO()
        override suspend fun setDateTime(enabled: Boolean): Unit = TODO()
        override suspend fun setTokenStats(enabled: Boolean): Unit = TODO()
        override suspend fun setFoldThinking(enabled: Boolean): Unit = TODO()
        override suspend fun setHttpBody(enabled: Boolean): Unit = TODO()
        override suspend fun setProfileName(name: String): Unit = TODO()
        override suspend fun setProfileAvatar(avatar: String): Unit = TODO()
        override suspend fun setProfilePersona(persona: String): Unit = TODO()
        override suspend fun setFontGroupId(id: String): Unit = TODO()
        override suspend fun setCustomFontGroups(groups: List<CustomFontGroup>): Unit = TODO()
        override suspend fun setFontSize(size: Int): Unit = TODO()
        override suspend fun setFontWeight(weight: Int): Unit = TODO()
        override suspend fun setCrashAutoLogEnabled(enabled: Boolean): Unit = TODO()
    }

    // 只实现 hasAnyMessage / seedGreeting（记录调用）；其余成员本测试不触达。
    private class FakeMessageRepo(var hasAny: Boolean = false) : MessageRepository {
        data class SeedCall(val sessionId: String, val groupId: String, val texts: List<String>, val selectedIndex: Int)
        var hasAnyCalls = 0
        val seeds = mutableListOf<SeedCall>()
        override suspend fun hasAnyMessage(sessionId: String): Boolean {
            hasAnyCalls++
            return hasAny
        }
        override suspend fun seedGreeting(
            sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long,
        ): ChatMessage {
            seeds += SeedCall(sessionId, groupId, texts, selectedIndex)
            return ChatMessage(id = "seeded_row_${seeds.size}", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(texts[selectedIndex])))
        }
        override suspend fun getWindow(
            sessionId: String,
            request: com.mine.minechat.core.model.TimelineWindowRequest,
        ): com.mine.minechat.core.model.TimelineWindow = error("Unexpected display window read")

        override suspend fun getTimeline(sessionId: String): SessionTimeline = TODO()
        override suspend fun appendUser(
            sessionId: String, id: String, parts: List<ChatMessagePart>, parentId: String?, source: String,
        ): ChatMessage = TODO()
        override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: com.mine.minechat.core.model.ReceiptPlacement?) = error("未使用")
        override suspend fun appendAssistant(
            sessionId: String, id: String, parentId: String, parts: List<ChatMessagePart>,
            modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?,
            createdAt: Long, finishedAt: Long?,
        ): ChatMessage = TODO()
        override suspend fun regenerate(
            existingId: String, id: String, parts: List<ChatMessagePart>,
            modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?,
            createdAt: Long, finishedAt: Long?,
        ): ChatMessage = TODO()
        override suspend fun insertSummary(
            sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?,
        ): ChatMessage = TODO()
        override suspend fun unfoldSummary(summaryId: String): Unit = TODO()
        override suspend fun versionsOf(messageId: String): List<ChatMessage> = TODO()
        override suspend fun selectVersion(messageId: String): Unit = TODO()
        override suspend fun delete(messageId: String): Unit = TODO()
        override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage = TODO()
        override suspend fun resetAfter(messageId: String): Unit = TODO()
    }

    private fun assistant(
        id: String = "a1",
        firstMessage: String = "",
        alternates: List<String> = emptyList(),
    ) = Assistant(
        id = id, name = "助手$id", avatar = "", modelId = "",
        firstMessage = firstMessage, alternateGreetings = alternates,
    )

    @Test
    fun `主开场白空整组不播——备用非空也不播`() = runBlocking {
        val settings = FakeSettingsRepo(UserProfile(name = "小明"))
        val seeder = GreetingSeeder(settings, FakeMessageRepo())
        assertTrue(seeder.resolveGreetings(assistant(firstMessage = "", alternates = listOf("备一", "备二"))).isEmpty())
        assertTrue(seeder.resolveGreetings(null).isEmpty())
        assertEquals(0, settings.profileFetches, "无候选不取档案（零 DataStore 读）")
    }

    @Test
    fun `宏解析替换用户宏`() = runBlocking {
        val seeder = GreetingSeeder(FakeSettingsRepo(UserProfile(name = "小明")), FakeMessageRepo())
        val resolved = seeder.resolveGreetings(
            assistant(firstMessage = "你好，{{user}}！", alternates = listOf("二位 {{user}}")),
        )
        assertEquals(listOf("你好，小明！", "二位 小明"), resolved)
    }

    @Test
    fun `逐条独立——setvar 不跨条污染`() = runBlocking {
        val seeder = GreetingSeeder(FakeSettingsRepo(UserProfile(name = "小明")), FakeMessageRepo())
        val resolved = seeder.resolveGreetings(
            assistant(firstMessage = "{{setvar::g::一}}首{{getvar::g}}", alternates = listOf("次{{getvar::g}}")),
        )
        assertEquals(listOf("首一", "次"), resolved, "第二条的 getvar 看不到第一条的 setvar（每条独立解析器）")
    }

    @Test
    fun `守卫——旧会话拒播不落库`() = runBlocking {
        val repo = FakeMessageRepo(hasAny = true)
        val seeder = GreetingSeeder(FakeSettingsRepo(UserProfile()), repo)
        val id = seeder.persistPending(
            "s1", "g1", assistant(firstMessage = "主"),
            GreetingPreview(listOf("预览文本")), "a1",
        )
        assertNull(id)
        assertTrue(repo.seeds.isEmpty(), "拒播不触发 seedGreeting（铁律「旧会话不动」）")
    }

    @Test
    fun `守卫先行——错配也先判空不解析`() = runBlocking {
        val settings = FakeSettingsRepo(UserProfile(name = "小明"))
        val repo = FakeMessageRepo(hasAny = true)
        val seeder = GreetingSeeder(settings, repo)
        seeder.persistPending(
            "s1", "g1", assistant(id = "b1", firstMessage = "新"),
            GreetingPreview(listOf("旧助手待发")), "a1",
        )
        assertEquals(0, settings.profileFetches, "守卫先于错配重解析（省一次宏解析与档案读）")
        assertTrue(repo.seeds.isEmpty())
    }

    @Test
    fun `正常播种——返回选中版本行 id 且钳界`() = runBlocking {
        val repo = FakeMessageRepo()
        val seeder = GreetingSeeder(FakeSettingsRepo(UserProfile()), repo)
        val id = seeder.persistPending(
            "s1", "g1", assistant(firstMessage = "主"),
            GreetingPreview(texts = listOf("t0", "t1", "t2"), selectedIndex = 99), "a1",
        )
        assertEquals("seeded_row_1", id)
        val call = repo.seeds.single()
        assertEquals("s1", call.sessionId)
        assertEquals("g1", call.groupId)
        assertEquals(listOf("t0", "t1", "t2"), call.texts)
        assertEquals(2, call.selectedIndex, "越界下标落库前钳到末位")
    }

    @Test
    fun `错配重解析——目标助手开场白落库`() = runBlocking {
        val settings = FakeSettingsRepo(UserProfile(name = "小明"))
        val repo = FakeMessageRepo()
        val seeder = GreetingSeeder(settings, repo)
        val id = seeder.persistPending(
            "s1", "g1", assistant(id = "b1", firstMessage = "新开场 {{user}}"),
            GreetingPreview(listOf("旧助手的预览")), "a1", // 待发态属于 a1，目标 b1 → 错配
        )
        assertEquals("seeded_row_1", id)
        assertEquals(listOf("新开场 小明"), repo.seeds.single().texts, "播种的是目标助手重解析结果，不是旧待发")
    }

    @Test
    fun `错配重解析后无开场白——拒播`() = runBlocking {
        val repo = FakeMessageRepo()
        val seeder = GreetingSeeder(FakeSettingsRepo(UserProfile(name = "小明")), repo)
        val id = seeder.persistPending(
            "s1", "g1", assistant(id = "b1", firstMessage = ""),
            GreetingPreview(listOf("旧助手的预览")), "a1",
        )
        assertNull(id)
        assertTrue(repo.seeds.isEmpty())
    }
}
