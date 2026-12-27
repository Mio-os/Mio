package com.mine.mio.feature.chat.component

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ProjectSkillFileContent
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.Workspace
import com.mine.mio.feature.chat.composer.SessionConfigViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkspaceProjectSkillsGateTest {

    @get:Rule
    val compose = createComposeRule()

    private class NoopSelectionStore : SelectionStore {
        override val modelId: Flow<String> = flowOf("")
        override val assistantId: Flow<String> = flowOf("")
        override val sessionId: Flow<String> = flowOf("")
        override suspend fun setModelId(id: String) = Unit
        override suspend fun setAssistantId(id: String) = Unit
        override suspend fun setSessionId(id: String) = Unit
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
        override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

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

    private fun sampleSkill(
        name: String = "deploy",
        trusted: Boolean = false,
        tampered: Boolean = false,
        sha256: String = "11112222333344445555666677778888",
        trustedSha256: String? = null,
        allowedTools: List<String> = emptyList(),
        auxiliaryFiles: List<String> = emptyList(),
        contentPreview: String = "# Skill",
        contentTruncated: Boolean = false,
    ) = ProjectSkillStatus(
        name = name,
        relPath = ".agents/skills/$name/SKILL.md",
        dirRelPath = ".agents/skills/$name",
        description = "desc-$name",
        trusted = trusted,
        tampered = tampered,
        sha256 = sha256,
        trustedSha256 = trustedSha256,
        allowedTools = allowedTools,
        auxiliaryFiles = auxiliaryFiles,
        sizeBytes = contentPreview.length.toLong(),
        contentPreview = contentPreview,
        contentTruncated = contentTruncated,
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
    fun `全部已信任或空列表时不渲染任何零信任横幅`() {
        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        val repo = object : FakeWorkspaceRepo() {
            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> =
                listOf(sampleSkill(name = "safe", trusted = true))
        }

        compose.setContent {
            MioTheme {
                WorkspaceProjectSkillsGateHost(
                    workspaceId = "default",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("审核").assertDoesNotExist()
        compose.onNodeWithText("忽略").assertDoesNotExist()
    }

    @Test
    fun `仅展示未信任与已变更技能并在弹窗内展示工具与预览后可一键信任关闭`() {
        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        val trustedCalls = mutableListOf<Triple<String, String, String?>>()
        var skills = listOf(
            sampleSkill(name = "already-ok", trusted = true),
            sampleSkill(
                name = "release-bot",
                trusted = false,
                sha256 = "aaaa1111bbbb2222cccc3333dddd4444",
                trustedSha256 = "99998888777766665555444433332222",
                allowedTools = listOf("shell_exec", "workenv_read_file"),
                auxiliaryFiles = listOf("scripts/release.sh"),
                contentPreview = "run release checklist",
                contentTruncated = true,
            ),
        )
        val repo = object : FakeWorkspaceRepo() {
            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> = skills
            override suspend fun trustProjectSkill(
                workspaceId: String,
                path: String,
                sha256: String?,
            ): ProjectSkillStatus {
                trustedCalls += Triple(workspaceId, path, sha256)
                val updated = skills.first { it.relPath == path }.copy(trusted = true, tampered = false, trustedSha256 = sha256)
                skills = skills.map { if (it.relPath == path) updated else it }
                return updated
            }
        }

        compose.setContent {
            MioTheme {
                WorkspaceProjectSkillsGateHost(
                    workspaceId = "ws-1",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("检测到工作区项目技能已变更（1 个），已重新拦截").assertIsDisplayed()
        compose.onNodeWithText("审核").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("release-bot").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("already-ok").assertDoesNotExist()
        compose.onNodeWithText("声明工具：shell_exec, workenv_read_file").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("附属文件：scripts/release.sh").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("run release checklist").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("预览已截断，完整内容请查看工作区文件").performScrollTo().assertIsDisplayed()

        compose.onNodeWithText("信任此技能").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(
            listOf(Triple("ws-1", ".agents/skills/release-bot/SKILL.md", "aaaa1111bbbb2222cccc3333dddd4444")),
            trustedCalls,
        )
        compose.onNodeWithText("信任此技能").assertDoesNotExist()
        compose.onNodeWithText("审核").assertDoesNotExist()
    }

    @Test
    fun `信任失败保留审核弹窗并显示错误提示且切节点自动清场`() {
        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        val inspectedNodes = mutableListOf<String>()
        val repo = object : FakeWorkspaceRepo() {
            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> {
                val nodeId = selection.activeNodeId.value
                inspectedNodes += nodeId
                return if (nodeId == "local") listOf(sampleSkill(name = "local-skill")) else emptyList()
            }

            override suspend fun trustProjectSkill(
                workspaceId: String,
                path: String,
                sha256: String?,
            ): ProjectSkillStatus? = throw IllegalStateException("远端拒绝写入")
        }

        compose.setContent {
            MioTheme {
                WorkspaceProjectSkillsGateHost(
                    workspaceId = "default",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("检测到未信任的工作区项目技能（1 个），默认已拦截").assertIsDisplayed()
        compose.onNodeWithText("审核").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("信任此技能").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("信任失败：远端拒绝写入").assertIsDisplayed()

        selection.reloadFrom(StartupSnapshot(), nodeId = "remote-b")
        compose.waitForIdle()
        // 首次探测("local") + 信任失败后自动刷新最新指纹("local") + 切节点重查("remote-b")
        assertEquals(listOf("local", "local", "remote-b"), inspectedNodes)
        compose.onNodeWithText("检测到未信任的工作区项目技能（1 个），默认已拦截").assertDoesNotExist()
    }

    @Test
    fun `SessionConfigViewModel 支持检查信任撤销技能并向错误流汇报失败且重抛取消`() = runBlocking {
        var revokeResult = true
        var throwCancel = false
        var current = listOf(sampleSkill(name = "audit", trusted = false))
        val repo = object : FakeWorkspaceRepo() {
            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> {
                if (throwCancel) throw CancellationException("cancelled")
                return current
            }

            override suspend fun trustProjectSkill(
                workspaceId: String,
                path: String,
                sha256: String?,
            ): ProjectSkillStatus {
                val updated = current.single().copy(trusted = true, trustedSha256 = sha256)
                current = listOf(updated)
                return updated
            }

            override suspend fun revokeProjectSkill(workspaceId: String, path: String): Boolean {
                if (!revokeResult) return false
                current = listOf(current.single().copy(trusted = false, trustedSha256 = null))
                return true
            }
        }
        val vm = createViewModel(repo)

        val initial = vm.inspectProjectSkills("ws-1")
        assertEquals(1, initial.size)
        assertEquals(false, initial.single().trusted)

        val afterTrust = vm.trustProjectSkill("ws-1", initial.single().relPath, initial.single().sha256)
        assertTrue(afterTrust!!.single().trusted)

        val afterRevoke = vm.revokeProjectSkill("ws-1", initial.single().relPath)
        assertEquals(false, afterRevoke!!.single().trusted)

        revokeResult = false
        var emittedError: String? = null
        val errJob = launch(start = CoroutineStart.UNDISPATCHED) { emittedError = vm.errors.first() }
        val failedRevoke = vm.revokeProjectSkill("ws-1", initial.single().relPath)
        errJob.join()
        assertNull(failedRevoke)
        assertEquals("撤销项目技能信任失败", emittedError)

        throwCancel = true
        var sawCancel = false
        try {
            vm.inspectProjectSkills("ws-1")
        } catch (_: CancellationException) {
            sawCancel = true
        }
        assertTrue(sawCancel)
    }

    @Test
    fun `trustProjectSkill 返回 null 且重查仍未信任时 ViewModel 与弹窗均报错且不误关闭`() {
        val skill = sampleSkill(name = "stubborn", trusted = false)
        var failReload = false
        val repo = object : FakeWorkspaceRepo() {
            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> {
                if (failReload) throw IllegalStateException("刷新超时")
                return listOf(skill)
            }

            override suspend fun trustProjectSkill(
                workspaceId: String,
                path: String,
                sha256: String?,
            ): ProjectSkillStatus? = null
        }
        val vm = createViewModel(repo)
        var emittedError: String? = null
        val vmResult = runBlocking {
            val errJob = launch(start = CoroutineStart.UNDISPATCHED) { emittedError = vm.errors.first() }
            val result = vm.trustProjectSkill("ws-1", skill.relPath, skill.sha256)
            errJob.join()
            result
        }
        assertNull(vmResult)
        assertEquals("信任项目技能失败", emittedError)

        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        compose.setContent {
            MioTheme {
                WorkspaceProjectSkillsGateHost(
                    workspaceId = "ws-1",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("审核").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("信任此技能").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("信任项目技能失败，该技能仍处于拦截状态").assertIsDisplayed()

        failReload = true
        compose.onNodeWithText("信任此技能").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("信任失败：刷新超时").assertIsDisplayed()
    }

    @Test
    fun `在途 inspectProjectSkills 与 trustProjectSkill 未返回时切节点丢弃过期结果与错误`() {
        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        val staleInspectGate = CompletableDeferred<Unit>()
        val localInspectStarted = CompletableDeferred<Unit>()
        val staleTrustGate = CompletableDeferred<ProjectSkillStatus?>()
        val trustStarted = CompletableDeferred<Unit>()
        var blockLocalInspect = false
        val repo = object : FakeWorkspaceRepo() {
            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> {
                val nodeAtStart = selection.activeNodeId.value
                return when (nodeAtStart) {
                    "local" -> {
                        if (blockLocalInspect) {
                            localInspectStarted.complete(Unit)
                            withContext(NonCancellable) { staleInspectGate.await() }
                        }
                        listOf(sampleSkill(name = "local-skill"))
                    }
                    else -> listOf(sampleSkill(name = "remote-skill"))
                }
            }

            override suspend fun trustProjectSkill(
                workspaceId: String,
                path: String,
                sha256: String?,
            ): ProjectSkillStatus? {
                trustStarted.complete(Unit)
                return staleTrustGate.await()
            }
        }

        compose.setContent {
            MioTheme {
                WorkspaceProjectSkillsGateHost(
                    workspaceId = "default",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("审核").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("信任此技能").performClick()
        compose.waitUntil(timeoutMillis = 2_000) { trustStarted.isCompleted }

        // 切换节点至 remote-b 后再释放旧节点的 trust 失败异常：不得污染 remote-b 状态或弹窗
        selection.reloadFrom(StartupSnapshot(), nodeId = "remote-b")
        compose.waitForIdle()
        staleTrustGate.completeExceptionally(IllegalStateException("过期节点错误"))
        compose.waitForIdle()
        compose.onNodeWithText("信任失败：过期节点错误").assertDoesNotExist()
        compose.onNodeWithText("审核").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("remote-skill").assertIsDisplayed()
        compose.onNodeWithText("local-skill").assertDoesNotExist()
        compose.onNodeWithText("信任失败：过期节点错误").assertDoesNotExist()
        compose.onNodeWithText("保持拦截").performClick()
        compose.waitForIdle()

        // 再验证不可取消的在途 inspectProjectSkills 晚归结果不会覆盖新节点状态
        blockLocalInspect = true
        selection.reloadFrom(StartupSnapshot(), nodeId = "local")
        compose.waitUntil(timeoutMillis = 2_000) { localInspectStarted.isCompleted }
        selection.reloadFrom(StartupSnapshot(), nodeId = "remote-b")
        compose.waitForIdle()
        staleInspectGate.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText("审核").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("remote-skill").assertIsDisplayed()
        compose.onNodeWithText("local-skill").assertDoesNotExist()
    }

    @Test
    fun `projectSkillsRevision 递增时在同一聊天页实时重查并弹出新发现的未信任技能`() {
        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        val revFlow = MutableStateFlow(0L)
        var currentSkills: List<ProjectSkillStatus> = emptyList()
        val repo = object : FakeWorkspaceRepo() {
            override val projectSkillsRevision: Flow<Long> = revFlow
            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> = currentSkills
        }

        compose.setContent {
            MioTheme {
                WorkspaceProjectSkillsGateHost(
                    workspaceId = "ws-live",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("审核").assertDoesNotExist()

        currentSkills = listOf(sampleSkill(name = "late-skill", trusted = false))
        revFlow.value = 1L
        compose.waitUntil(timeoutMillis = 2_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("检测到未信任的工作区项目技能（1 个），默认已拦截"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("审核").assertIsDisplayed()
    }

    @Test
    fun `空 sha256 且非 tampered 时必须禁用信任按钮并提示指纹异常且修订递增清空忽略态`() {
        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        val revFlow = MutableStateFlow(0L)
        val noHashSkill = sampleSkill(
            name = "symlink-unverifiable",
            trusted = false,
            tampered = false,
            sha256 = "",
            trustedSha256 = null,
        )
        val repo = object : FakeWorkspaceRepo() {
            override val projectSkillsRevision: Flow<Long> = revFlow
            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> = listOf(noHashSkill)
        }

        compose.setContent {
            MioTheme {
                WorkspaceProjectSkillsGateHost(
                    workspaceId = "ws-blank-sha",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        // T2-I17: Dismiss banner, then revision bumps (e.g., trust/revoke or external change) -> banner must reappear!
        compose.onNodeWithText("忽略").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("审核").assertDoesNotExist()

        revFlow.value = 1L
        compose.waitUntil(timeoutMillis = 2_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("审核"))
                .fetchSemanticsNodes().isNotEmpty()
        }

        // T2-C11: Even when !isTampered, blank sha256 MUST disable "信任此技能" and show warning
        compose.onNodeWithText("审核").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("无法校验指纹，请先排查符号链接或异常文件").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("信任此技能").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `支持在审核弹窗内只读查看完整 SKILL_md 与附属文件并正确解析回退工作区 ID`() {
        // T2-C13: blank effectiveConfig.workspaceId falls back to configOwner.workspaceId
        assertEquals(
            "ws-owner",
            resolveGateWorkspaceId(
                effectiveConfig = SessionConfig(workspaceId = ""),
                configOwner = com.mine.mio.core.domain.session.SessionConfigOwner(sessionId = null, workspaceId = "ws-owner"),
            ),
        )
        assertEquals(
            "ws-explicit",
            resolveGateWorkspaceId(
                effectiveConfig = SessionConfig(workspaceId = "ws-explicit"),
                configOwner = com.mine.mio.core.domain.session.SessionConfigOwner(sessionId = "s1", workspaceId = "ws-owner"),
            ),
        )

        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        val bigSkill = sampleSkill(
            name = "big-doc",
            trusted = false,
            auxiliaryFiles = listOf("scripts/run.sh"),
            contentPreview = "# Head Only",
            contentTruncated = true,
        )
        val repo = object : FakeWorkspaceRepo() {
            override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> = listOf(bigSkill)
            override suspend fun readProjectSkillFile(
                workspaceId: String,
                path: String,
                file: String,
            ): ProjectSkillFileContent = when (file) {
                "SKILL.md" -> ProjectSkillFileContent(file, "# Full Uncut Body\nANDROID_TAIL_OK", 34L, "sha_full")
                else -> ProjectSkillFileContent(file, "echo ANDROID_AUX_OK", 19L, "sha_aux")
            }
        }

        compose.setContent {
            MioTheme {
                WorkspaceProjectSkillsGateHost(
                    workspaceId = "ws-big",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("审核").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("查看完整 SKILL.md").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("# Full Uncut Body\nANDROID_TAIL_OK").performScrollTo().assertIsDisplayed()

        compose.onNodeWithText("查看 scripts/run.sh").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("echo ANDROID_AUX_OK").performScrollTo().assertIsDisplayed()
    }
}
