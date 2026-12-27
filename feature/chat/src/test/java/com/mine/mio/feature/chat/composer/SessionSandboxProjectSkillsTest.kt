package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.Workspace
import com.mine.mio.core.model.WorkspaceHookRule
import com.mine.mio.core.model.WorkspaceHooksStatus
import com.mine.mio.feature.chat.component.WorkspaceHooksBannerBar
import com.mine.mio.feature.chat.component.WorkspaceProjectSkillsBannerBar
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SessionSandboxProjectSkillsTest {

    @get:Rule
    val compose = createComposeRule()

    private class NoopSessionRepo : SessionRepository {
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override suspend fun getById(id: String): ChatSession? = null
        override fun observeById(id: String): Flow<ChatSession?> = flowOf(null)
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) = Unit
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun delete(ids: List<String>) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    private class NoopConfigRepo : ConfigRepository {
        override fun observeGlobal(): Flow<SessionConfig> = flowOf(SessionConfig())
        override suspend fun global(): SessionConfig = SessionConfig()
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) = Unit
    }

    private class NoopAssistantRepo : AssistantRepository {
        override val assistants: Flow<List<Assistant>> = flowOf(emptyList())
        override fun assistantsSnapshot(): List<Assistant> = emptyList()
        override suspend fun assistantsNow(): List<Assistant> = emptyList()
        override suspend fun getById(id: String): Assistant? = null
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
    }

    private class NoopPresetRepo : PresetRepository {
        override val presets: Flow<List<TavernPreset>> = flowOf(emptyList())
        override suspend fun getById(id: String): TavernPreset? = null
        override suspend fun upsert(preset: TavernPreset) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class NoopRegexRepo : RegexGroupRepository {
        override val groupsWithCount: Flow<List<RegexGroup>> = flowOf(emptyList())
        override suspend fun getById(id: String): RegexGroup? = null
        override suspend fun create(name: String): String = ""
        override suspend fun rename(id: String, name: String) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private open class FakeWorkspaceRepo : WorkspaceRepository {
        override val workspaces: Flow<List<Workspace>> = flowOf(emptyList())
        override suspend fun getById(id: String): Workspace? = null
        override suspend fun create(name: String, path: String): Workspace = throw UnsupportedOperationException()
        override suspend fun rename(id: String, name: String) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun skill(
        name: String,
        trusted: Boolean = false,
        tampered: Boolean = false,
        sha256: String = "abcdef1234567890",
        trustedSha256: String? = null,
    ) = ProjectSkillStatus(
        name = name,
        relPath = ".agents/skills/${name.ifBlank { "fallback-dir" }}/SKILL.md",
        dirRelPath = ".agents/skills/${name.ifBlank { "fallback-dir" }}",
        trusted = trusted,
        tampered = tampered,
        sha256 = sha256,
        trustedSha256 = trustedSha256,
    )

    private fun createViewModel(repo: WorkspaceRepository): SessionConfigViewModel =
        SessionConfigViewModel(
            configs = SessionConfigAccess(NoopSessionRepo(), NoopConfigRepo()),
            assistantRepo = NoopAssistantRepo(),
            sessionRepo = NoopSessionRepo(),
            presetRepo = NoopPresetRepo(),
            regexRepo = NoopRegexRepo(),
            workspaceRepo = repo,
        )

    @Test
    fun `SessionSandboxSection renders trust states blank name fallback busy state and callbacks`() {
        val trustedClicked = mutableListOf<String>()
        val revokedClicked = mutableListOf<String>()
        val trustedSkill = skill(name = "ok-skill", trusted = true)
        val untrustedSkill = skill(name = "new-skill", trusted = false)
        val tamperedSkill = skill(
            name = "",
            trusted = false,
            tampered = true,
            trustedSha256 = "0000111122223333",
        )

        compose.setContent {
            MioTheme {
                SessionSandboxSection(
                    config = SessionConfig(),
                    hasSandboxCap = false,
                    sandboxBackend = null,
                    sandboxReady = false,
                    hooksStatus = null,
                    revokingHooks = false,
                    projectSkills = listOf(trustedSkill, untrustedSkill, tamperedSkill),
                    busySkillPath = null,
                    onSandboxModeChange = {},
                    onSandboxNetworkChange = {},
                    onAutoCheckpointsChange = {},
                    onRevokeHooks = {},
                    onTrustProjectSkill = { trustedClicked += it.relPath },
                    onRevokeProjectSkill = { revokedClicked += it.relPath },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("项目技能 · ok-skill").assertIsDisplayed()
        compose.onNodeWithText("已信任 · .agents/skills/ok-skill/SKILL.md · SHA abcdef1234").assertIsDisplayed()
        compose.onNodeWithText("项目技能 · new-skill").assertIsDisplayed()
        compose.onNodeWithText("未信任 · 已拦截 · .agents/skills/new-skill/SKILL.md · SHA abcdef1234").assertIsDisplayed()
        compose.onNodeWithText("项目技能 · .agents/skills/fallback-dir").assertIsDisplayed()
        compose.onNodeWithText("已变更 · 已拦截 · .agents/skills/fallback-dir/SKILL.md · SHA abcdef1234").assertIsDisplayed()

        compose.onNodeWithText("撤销信任").performClick()
        assertEquals(listOf(trustedSkill.relPath), revokedClicked)

        compose.onAllNodes(androidx.compose.ui.test.hasText("审核信任"))[0].performClick()
        compose.onAllNodes(androidx.compose.ui.test.hasText("审核信任"))[1].performClick()
        assertEquals(listOf(untrustedSkill.relPath, tamperedSkill.relPath), trustedClicked)
    }

    @Test
    fun `SessionSandboxSection disables project skill actions while another skill is busy`() {
        val trustedSkill = skill(name = "ok-skill", trusted = true)
        val untrustedSkill = skill(name = "busy-skill", trusted = false)

        compose.setContent {
            MioTheme {
                SessionSandboxSection(
                    config = SessionConfig(),
                    hasSandboxCap = false,
                    sandboxBackend = null,
                    sandboxReady = false,
                    hooksStatus = null,
                    revokingHooks = false,
                    projectSkills = listOf(trustedSkill, untrustedSkill),
                    busySkillPath = untrustedSkill.relPath,
                    onSandboxModeChange = {},
                    onSandboxNetworkChange = {},
                    onAutoCheckpointsChange = {},
                    onRevokeHooks = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("撤销信任").assertIsNotEnabled()
        compose.onNodeWithText("信任中…").assertIsNotEnabled()
    }

    @Test
    fun `stacked hooks and project skills banners both render headlines and actions simultaneously`() {
        val hooks = WorkspaceHooksStatus(
            workspaceId = "ws-1",
            exists = true,
            trusted = false,
            sha256 = "hook-sha",
            hooks = listOf(WorkspaceHookRule(event = "pre_tool", command = "echo hi")),
        )
        val untrusted = listOf(skill(name = "repo-skill", trusted = false))

        compose.setContent {
            MioTheme {
                Column {
                    WorkspaceHooksBannerBar(status = hooks, onReview = {}, onDismiss = {})
                    WorkspaceProjectSkillsBannerBar(untrustedSkills = untrusted, onReview = {}, onDismiss = {})
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("检测到未信任的工作区钩子（1 条），默认已拦截").assertIsDisplayed()
        compose.onNodeWithText("检测到未信任的工作区项目技能（1 个），默认已拦截").assertIsDisplayed()
        assertEquals(2, compose.onAllNodes(androidx.compose.ui.test.hasText("审核")).fetchSemanticsNodes().size)
        assertEquals(2, compose.onAllNodes(androidx.compose.ui.test.hasText("忽略")).fetchSemanticsNodes().size)
    }

    @Test
    fun `trustProjectSkill requires positive post-trust confirmation when inspect returns empty or untrusted`() = runBlocking {
        val target = skill(name = "ghost", trusted = false)
        var refreshed: List<ProjectSkillStatus> = emptyList()
        val repo = object : FakeWorkspaceRepo() {
            override suspend fun trustProjectSkill(
                workspaceId: String,
                path: String,
                sha256: String?,
            ): ProjectSkillStatus = target.copy(trusted = true, trustedSha256 = sha256)

            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> = refreshed
        }
        val vm = createViewModel(repo)

        var err1: String? = null
        val j1 = launch(start = CoroutineStart.UNDISPATCHED) { err1 = vm.errors.first() }
        val r1 = vm.trustProjectSkill("ws-1", target.relPath, target.sha256)
        j1.join()
        assertNull(r1)
        assertEquals("信任项目技能失败", err1)

        refreshed = listOf(target.copy(trusted = false))
        var err2: String? = null
        val j2 = launch(start = CoroutineStart.UNDISPATCHED) { err2 = vm.errors.first() }
        val r2 = vm.trustProjectSkill("ws-1", target.relPath, target.sha256)
        j2.join()
        assertNull(r2)
        assertEquals("信任项目技能失败", err2)

        // updated == null must fail even if refreshed reports trusted = true
        var updatedReturn: ProjectSkillStatus? = null
        val repoNull = object : FakeWorkspaceRepo() {
            override suspend fun trustProjectSkill(
                workspaceId: String,
                path: String,
                sha256: String?,
            ): ProjectSkillStatus? = updatedReturn

            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> =
                listOf(target.copy(trusted = true))
        }
        val vmNull = createViewModel(repoNull)
        var err3: String? = null
        val j3 = launch(start = CoroutineStart.UNDISPATCHED) { err3 = vmNull.errors.first() }
        val r3 = vmNull.trustProjectSkill("ws-1", target.relPath, target.sha256)
        j3.join()
        assertNull(r3)
        assertEquals("信任项目技能失败", err3)
    }
}
