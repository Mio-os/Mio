package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import kotlinx.coroutines.CancellationException

import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.automation.AutomationResultNotices
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.repository.BundledSkill
import com.mine.mio.core.domain.repository.ContainerFileRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.domain.repository.HostFsRepository
import com.mine.mio.core.domain.repository.ListSkillResult
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.ProjectSkillFileContent
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.StorageStats
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.UnifiedSkillItem
import com.mine.mio.core.model.UsageStats
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerCapability
import com.mine.mio.core.model.ContainerExtension
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.ContainerFileText
import com.mine.mio.core.model.ContainerStats
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.Workspace
import com.mine.mio.core.model.WorkspaceHooksStatus
import com.mine.mio.core.model.text.FileWindowedTextSource
import com.mine.mio.core.model.text.WindowedTextSource
import com.mine.mio.core.server.api.AutomationManualRunDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.BundledSkillDto
import com.mine.mio.core.server.api.ContainerCreateEntryDto
import com.mine.mio.core.server.api.ContainerImportDto
import com.mine.mio.core.server.api.ContainerWriteTextDto
import com.mine.mio.core.server.api.CreateRegexGroupDto
import com.mine.mio.core.server.api.CreateWorkspaceDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.RevokeProjectSkillRequestDto
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.SkillListDto
import com.mine.mio.core.server.api.SkillPathDto
import com.mine.mio.core.server.api.HostDirectoryCreateDto
import com.mine.mio.core.server.api.SkillTextWriteDto
import com.mine.mio.core.server.api.StringValueDto
import com.mine.mio.core.server.api.TrustProjectSkillRequestDto
import com.mine.mio.core.server.api.TrustProjectSkillResponseDto
import com.mine.mio.core.server.api.TrustWorkspaceHooksRequestDto
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update

internal class RemoteContainerRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<Container>>? = null,
) : ContainerRepository {
    private val containersFlow: RemoteCachedFlow<List<Container>> =
        remoteObservedFlow(stream, InvalidateScopes.CONTAINERS, diskSlot = diskSlot) { client.get("/containers") }

    override val containers: Flow<List<Container>> = containersFlow
    override suspend fun getById(id: String): Container? = client.getOrNull("/containers/${enc(id)}")
    override suspend fun create(name: String): Container =
        client.post<NameDto, Container>("/containers", NameDto(name)).also { containersFlow.refreshNow() }
    override suspend fun rename(id: String, name: String) {
        client.patch<NameDto, BoolResponseDto>("/containers/${enc(id)}/name", NameDto(name))
        containersFlow.refreshNow()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/containers/${enc(id)}")
        containersFlow.refreshNow()
    }
    override suspend fun extension(id: String): ContainerExtension? = client.getOrNull("/containers/${enc(id)}/extension")
    override suspend fun setExtension(id: String, extension: ContainerExtension) {
        client.put<ContainerExtension, BoolResponseDto>("/containers/${enc(id)}/extension", extension)
        containersFlow.refreshNow()
    }
    override suspend fun resolveContainerDirectory(id: String, path: String): String? =
        client.get<StringValueDto>("/containers/${enc(id)}/resolve-dir?path=${enc(path)}").value
}

internal class RemoteHostFsRepository(
    private val client: RemoteHttpClient,
) : HostFsRepository {
    override suspend fun browseRoots(workspaceId: String): HostDirectoryRoots =
        client.get("/host-fs/roots?workspaceId=${enc(workspaceId)}")
    override suspend fun listDirectories(workspaceId: String, path: String, includeFiles: Boolean): HostDirectoryListing =
        client.get(
            "/host-fs/dirs?workspaceId=${enc(workspaceId)}&path=${enc(path)}&includeFiles=$includeFiles",
        )
    override suspend fun createDirectory(workspaceId: String, parentPath: String, name: String): String? =
        client.post<HostDirectoryCreateDto, StringValueDto>(
            "/host-fs/mkdir",
            HostDirectoryCreateDto(workspaceId, parentPath, name),
        ).value
    override suspend fun resolveDefaultDirectory(path: String): String? =
        client.get<StringValueDto>("/host-fs/resolve-dir?path=${enc(path)}").value
}

internal class RemoteWorkspaceRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<Workspace>>? = null,
) : WorkspaceRepository {
    private val workspacesFlow =
        remoteObservedFlow(stream, InvalidateScopes.WORKSPACE, diskSlot = diskSlot) { client.get<List<Workspace>>("/workspaces") }
    private val projectSkillScopes = setOf(InvalidateScopes.WORKSPACE, InvalidateScopes.SKILLS)
    private val localSkillMutationRev = AtomicLong(0L)
    private val projectSkillRev = MutableStateFlow(0L)
    private fun syncProjectSkillRev() {
        val target = localSkillMutationRev.get() + stream.scopeInvalidationEpoch(projectSkillScopes)
        projectSkillRev.update { cur -> maxOf(cur, target) }
    }
    private fun bumpProjectSkillRev() {
        localSkillMutationRev.incrementAndGet()
        syncProjectSkillRev()
    }
    override val workspaces: Flow<List<Workspace>> = workspacesFlow
    override val projectSkillsRevision: Flow<Long> = callbackFlow {
        val handle = stream.registerInvalidationListener(projectSkillScopes) { syncProjectSkillRev() }
        syncProjectSkillRev()
        try {
            projectSkillRev.collect { send(it) }
        } finally {
            handle.close()
        }
    }
    override suspend fun getById(id: String): Workspace? = client.getOrNull("/workspaces/${enc(id)}")
    override suspend fun create(name: String, path: String): Workspace =
        client.post<CreateWorkspaceDto, Workspace>("/workspaces", CreateWorkspaceDto(name, path))
            .also { workspacesFlow.refreshNow() }
    override suspend fun rename(id: String, name: String) {
        client.patch<NameDto, BoolResponseDto>("/workspaces/${enc(id)}/name", NameDto(name))
        workspacesFlow.refreshNow()
    }
    override suspend fun updateAvatar(id: String, avatar: String) {
        client.patch<StringValueDto, BoolResponseDto>("/workspaces/${enc(id)}/avatar", StringValueDto(avatar))
        workspacesFlow.refreshNow()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/workspaces/${enc(id)}")
        workspacesFlow.refreshNow()
    }
    override suspend fun inspectHooks(workspaceId: String): WorkspaceHooksStatus =
        client.getOrNull<WorkspaceHooksStatus>("/workspaces/${enc(workspaceId)}/hooks")
            ?: WorkspaceHooksStatus(workspaceId = workspaceId, exists = false, trusted = false)
    override suspend fun trustHooks(workspaceId: String, sha256: String?): WorkspaceHooksStatus =
        client.post<TrustWorkspaceHooksRequestDto, WorkspaceHooksStatus>(
            "/workspaces/${enc(workspaceId)}/hooks/trust",
            TrustWorkspaceHooksRequestDto(sha256),
        ).also { workspacesFlow.refreshNow() }
    override suspend fun revokeHooks(workspaceId: String): Boolean =
        runSuspendCatching { client.delete<BoolResponseDto>("/workspaces/${enc(workspaceId)}/hooks/trust").ok }
            .getOrDefault(false)
            .also {
                if (it) {
                    bumpProjectSkillRev()
                    workspacesFlow.refreshNow()
                }
            }
    override suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> = try {
        client.get("/workspaces/${enc(workspaceId)}/skills")
    } catch (e: RemoteApiException) {
        if (e.statusCode == 404 || e.statusCode == 501) emptyList() else throw e
    }
    override suspend fun readProjectSkillFile(
        workspaceId: String,
        path: String,
        file: String,
    ): ProjectSkillFileContent = client.get(
        "/workspaces/${enc(workspaceId)}/skills/file?path=${enc(path)}&file=${enc(file)}",
    )
    override suspend fun trustProjectSkill(workspaceId: String, path: String, sha256: String?): ProjectSkillStatus? =
        client.post<TrustProjectSkillRequestDto, TrustProjectSkillResponseDto>(
            "/workspaces/${enc(workspaceId)}/skills/trust",
            TrustProjectSkillRequestDto(path, sha256),
        ).also {
            if (it.ok) {
                bumpProjectSkillRev()
                workspacesFlow.refreshNow()
            }
        }.let { if (it.ok) it.status else null }
    override suspend fun revokeProjectSkill(workspaceId: String, path: String): Boolean =
        client.post<RevokeProjectSkillRequestDto, BoolResponseDto>(
            "/workspaces/${enc(workspaceId)}/skills/revoke",
            RevokeProjectSkillRequestDto(path),
        ).ok.also {
            if (it) {
                bumpProjectSkillRev()
                workspacesFlow.refreshNow()
            }
        }
}

internal class RemoteContainerFileRepository(
    private val client: RemoteHttpClient,
    private val cacheDir: File,
) : ContainerFileRepository {
    override suspend fun listDir(containerId: String, relPath: String): List<ContainerFileEntry>? =
        client.getOrNull("/containers/${enc(containerId)}/files?path=${enc(relPath)}")
    override suspend fun exportTo(containerId: String, relPath: String, dest: File): Boolean =
        when (client.downloadToFile("/containers/${enc(containerId)}/files/raw?path=${enc(relPath)}", dest)) {
            is RemoteFileDownloadResult.Downloaded, RemoteFileDownloadResult.NotModified -> dest.isFile
            RemoteFileDownloadResult.NotFound -> false
        }
    override suspend fun readText(containerId: String, relPath: String, maxBytes: Int): ContainerFileText? =
        client.getOrNull("/containers/${enc(containerId)}/files/text?path=${enc(relPath)}&maxBytes=$maxBytes")
    override suspend fun importFile(containerId: String, relDir: String, name: String, bytes: ByteArray): String? =
        client.post<ContainerImportDto, StringValueDto>(
            "/containers/${enc(containerId)}/files/import",
            ContainerImportDto(relDir, name, Base64.getEncoder().encodeToString(bytes)),
        ).value
    override suspend fun createEntry(containerId: String, relDir: String, name: String, isDirectory: Boolean): Boolean =
        client.post<ContainerCreateEntryDto, BoolResponseDto>(
            "/containers/${enc(containerId)}/files/entry",
            ContainerCreateEntryDto(relDir, name, isDirectory),
        ).ok
    override suspend fun delete(containerId: String, relPath: String): Boolean =
        client.delete<BoolResponseDto>("/containers/${enc(containerId)}/files?path=${enc(relPath)}").ok
    override suspend fun writeText(containerId: String, relPath: String, content: String, encodingName: String): Boolean =
        client.put<ContainerWriteTextDto, BoolResponseDto>(
            "/containers/${enc(containerId)}/files/text",
            ContainerWriteTextDto(relPath, content, encodingName),
        ).ok
    override suspend fun openWindowed(containerId: String, relPath: String): WindowedTextSource? {
        val safeName = relPath.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "file.txt" }
        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$containerId::$relPath".toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it) }
        val dest = File(File(cacheDir, key).apply { mkdirs() }, safeName)
        if (!exportTo(containerId, relPath, dest)) return null
        val kind = FileClassifier.classify(safeName, FileClassifier.readHead(dest)).kind
        if (kind != FileKind.Text) return null
        return runCatching { FileWindowedTextSource.open(dest) }.getOrNull()
    }
    override suspend fun exportZip(containerId: String): ByteArray? = client.getBytesOrNull("/containers/${enc(containerId)}/export-zip")
    override suspend fun stats(containerId: String): ContainerStats = client.get("/containers/${enc(containerId)}/stats")
    override suspend fun capabilities(): ContainerCapability = client.get("/containers/capabilities")
}

internal class RemotePresetRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<TavernPreset>>? = null,
) : PresetRepository {
    private val presetsFlow =
        remoteObservedFlow(stream, InvalidateScopes.PRESETS, diskSlot = diskSlot) { client.get<List<TavernPreset>>("/presets") }
    override val presets: Flow<List<TavernPreset>> = presetsFlow
    override suspend fun getById(id: String): TavernPreset? = client.getOrNull("/presets/${enc(id)}")
    override suspend fun upsert(preset: TavernPreset) {
        client.put<TavernPreset, TavernPreset>("/presets/${enc(preset.id)}", preset)
        presetsFlow.refreshNow()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/presets/${enc(id)}")
        presetsFlow.refreshNow()
    }
}

internal class RemoteRegexRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val flowRegistry: RemoteFlowRegistry = RemoteFlowRegistry(stream),
) : RegexRepository {
    private val globalScriptsFlow =
        remoteObservedFlow(stream, InvalidateScopes.REGEX) { client.get<List<RegexScript>>("/regex") }
    override val globalScripts: Flow<List<RegexScript>> = globalScriptsFlow
    override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> =
        flowRegistry.getOrCreate("regex:owner:$assistantId", InvalidateScopes.REGEX) { getPrivateForAssistant(assistantId) }
    override fun observeByGroup(groupId: String): Flow<List<RegexScript>> =
        flowRegistry.getOrCreate("regex:group:$groupId", InvalidateScopes.REGEX) { client.get("/regex?groupId=${enc(groupId)}") }
    override suspend fun getById(id: String): RegexScript? = client.getOrNull("/regex/${enc(id)}")
    override suspend fun getByIds(ids: List<String>): List<RegexScript> = ids.mapNotNull { getById(it) }
    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> =
        client.get("/regex?assistantId=${enc(assistantId)}")
    override suspend fun upsert(script: RegexScript) {
        client.put<RegexScript, RegexScript>("/regex/${enc(script.id)}", script)
        globalScriptsFlow.refreshNow()
        flowRegistry.refreshByScope(InvalidateScopes.REGEX)
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/regex/${enc(id)}")
        globalScriptsFlow.refreshNow()
        flowRegistry.refreshByScope(InvalidateScopes.REGEX)
    }
}

internal class RemoteRegexGroupRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<RegexGroup>>? = null,
) : RegexGroupRepository {
    private val groupsFlow =
        remoteObservedFlow(stream, InvalidateScopes.REGEX, diskSlot = diskSlot) { client.get<List<RegexGroup>>("/regex-groups") }
    override val groupsWithCount: Flow<List<RegexGroup>> = groupsFlow
    override suspend fun getById(id: String): RegexGroup? =
        client.get<List<RegexGroup>>("/regex-groups").firstOrNull { it.id == id }
    override suspend fun create(name: String): String = create(name, null)
    override suspend fun create(name: String, ownerAssistantId: String?): String =
        client.post<CreateRegexGroupDto, StringValueDto>(
            "/regex-groups",
            CreateRegexGroupDto(name = name, ownerAssistantId = ownerAssistantId),
        ).value.orEmpty().also { groupsFlow.refreshNow() }
    override suspend fun rename(id: String, name: String) {
        client.patch<NameDto, BoolResponseDto>("/regex-groups/${enc(id)}/name", NameDto(name))
        groupsFlow.refreshNow()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/regex-groups/${enc(id)}")
        groupsFlow.refreshNow()
    }
}

internal class RemoteSkillRepository(
    private val client: RemoteHttpClient,
) : SkillRepository {
    @Volatile
    override var errorMessage: String? = null
        private set

    override suspend fun list(): ListSkillResult = try {
        val dto = client.get<SkillListDto>("/skills")
        errorMessage = dto.errorMessage
        ListSkillResult(dto.summaries, dto.errorMessage)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        errorMessage = e.message
        ListSkillResult(emptyList(), e.message)
    }
    override suspend fun create(name: String): Boolean =
        runSuspendCatching { client.post<NameDto, BoolResponseDto>("/skills", NameDto(name)).ok }.getOrDefault(false)
    override fun skillMdTemplate(skillName: String): String = "---\nname: $skillName\ndescription: \"\"\n---\n"
    override suspend fun delete(name: String): Boolean =
        runSuspendCatching { client.delete<BoolResponseDto>("/skills/${enc(name)}").ok }.getOrDefault(false)
    override suspend fun tree(name: String, relPath: String): List<SkillFileEntry>? =
        client.getOrNull("/skills/${enc(name)}/tree?path=${enc(relPath)}")
    override suspend fun readText(name: String, relPath: String): String? =
        client.getOrNull<StringValueDto>("/skills/${enc(name)}/text?path=${enc(relPath)}")?.value
    override suspend fun writeText(name: String, relPath: String, content: String): Boolean =
        runSuspendCatching {
            client.put<SkillTextWriteDto, BoolResponseDto>("/skills/${enc(name)}/text", SkillTextWriteDto(relPath, content)).ok
        }.getOrDefault(false)
    override suspend fun createFolder(name: String, relPath: String): Boolean =
        runSuspendCatching {
            client.post<SkillPathDto, BoolResponseDto>("/skills/${enc(name)}/folder", SkillPathDto(relPath)).ok
        }.getOrDefault(false)
    override suspend fun deleteEntry(name: String, relPath: String): Boolean =
        runSuspendCatching {
            client.delete<BoolResponseDto>("/skills/${enc(name)}/entry?path=${enc(relPath)}").ok
        }.getOrDefault(false)
    override suspend fun listBundled(): List<BundledSkill> =
        runSuspendCatching {
            client.get<List<BundledSkillDto>>("/skills/bundled").map { BundledSkill(it.id, it.name, it.description, it.sourceLabel) }
        }.getOrDefault(emptyList())
    override suspend fun readBundled(id: String): String? =
        client.getOrNull<StringValueDto>("/skills/bundled/${enc(id)}")?.value
    override suspend fun listUnifiedCatalog(): List<UnifiedSkillItem> =
        runSuspendCatching { client.get<List<UnifiedSkillItem>>("/skills/catalog") }.getOrDefault(emptyList())
}

internal class RemoteMcpServerRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<McpServer>>? = null,
) : McpServerRepository {
    private val serversFlow =
        remoteObservedFlow(stream, InvalidateScopes.MCP, diskSlot = diskSlot) { client.get<List<McpServer>>("/mcp-servers") }
    override val servers: Flow<List<McpServer>> = serversFlow
    override suspend fun getById(id: String): McpServer? = client.getOrNull("/mcp-servers/${enc(id)}")
    override suspend fun upsert(server: McpServer) {
        client.put<McpServer, McpServer>("/mcp-servers/${enc(server.id)}", server)
        serversFlow.refreshNow()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/mcp-servers/${enc(id)}")
        serversFlow.refreshNow()
    }
}

internal class RemoteAutomationRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val flowRegistry: RemoteFlowRegistry = RemoteFlowRegistry(stream),
    tasksDiskSlot: SwrDiskSlot<List<AutomationTask>>? = null,
) : AutomationRepository {
    private val tasksFlow =
        remoteObservedFlow(stream, InvalidateScopes.AUTOMATIONS, diskSlot = tasksDiskSlot) {
            client.get<List<AutomationTask>>("/automations")
        }
    override val tasks: Flow<List<AutomationTask>> = tasksFlow

    private suspend fun refreshAutomations() {
        tasksFlow.refreshNow()
        flowRegistry.refreshByScope(InvalidateScopes.AUTOMATIONS)
    }

    override suspend fun getById(id: String): AutomationTask? = client.getOrNull("/automations/${enc(id)}")

    override suspend fun upsert(task: AutomationTask) {
        client.put<AutomationTask, AutomationTask>("/automations/${enc(task.id)}", task)
        refreshAutomations()
    }

    override fun observeConfigBase(anchorType: String, anchorId: String): Flow<AgentConfigBaseline?> {
        if (anchorType.isBlank()) return flowOf(null)
        return flowRegistry.getOrCreate(
            "automation:configBase:$anchorType:$anchorId",
            InvalidateScopes.CONFIG,
            InvalidateScopes.SESSIONS,
        ) {
            client.get<com.mine.mio.core.server.api.AutomationConfigBaseResponseDto>(
                "/automations/config-base?anchorType=${enc(anchorType)}&anchorId=${enc(anchorId)}",
            ).baseline
        }
    }

    override suspend fun createWithBindings(
        task: AutomationTask,
        overrides: AgentConfigOverrides,
        sessionAssistantId: String?,
    ): AutomationCreateResult {
        val dto = com.mine.mio.core.server.api.AutomationCreateDto(task, overrides, sessionAssistantId)
        val raw = client.post<com.mine.mio.core.server.api.AutomationCreateDto, StringValueDto>(
            "/automations/create",
            dto,
        ).value
        refreshAutomations()
        return raw?.let { runCatching { AutomationCreateResult.valueOf(it) }.getOrNull() }
            ?: AutomationCreateResult.CREATED
    }

    override suspend fun copyTask(id: String, title: String) {
        client.post<NameDto, BoolResponseDto>("/automations/${enc(id)}/copy", NameDto(title))
        refreshAutomations()
    }

    override suspend fun setScope(id: String, target: AutomationTarget): AutomationScopeResult {
        val assistantId = (target as? AutomationTarget.Session)?.assistantId
        val dto = com.mine.mio.core.server.api.AutomationScopeDto(target.anchorType, target.anchorId, assistantId)
        val raw = client.patch<com.mine.mio.core.server.api.AutomationScopeDto, StringValueDto>(
            "/automations/${enc(id)}/scope",
            dto,
        ).value
        refreshAutomations()
        return raw?.let { runCatching { AutomationScopeResult.valueOf(it) }.getOrNull() }
            ?: AutomationScopeResult.APPLIED
    }

    override suspend fun updateBinding(
        id: String,
        field: kotlin.reflect.KProperty1<SessionConfig, *>,
        transform: ((SessionConfig) -> SessionConfig)?,
    ) {
        val current = getById(id) ?: return
        val values = transform?.invoke(
            com.mine.mio.core.domain.session.AgentConfigResolver.explicitAutomationValues(current.bindingOverrides),
        )
        patchBindingField(id, field.name, values)
    }

    override suspend fun patchBindingField(id: String, fieldName: String, values: SessionConfig?) {
        client.patch<com.mine.mio.core.server.api.AutomationBindingPatchDto, BoolResponseDto>(
            "/automations/${enc(id)}/binding",
            com.mine.mio.core.server.api.AutomationBindingPatchDto(fieldName, values),
        )
        refreshAutomations()
    }

    override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int) = false

    override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?) = false

    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/automations/${enc(id)}")
        refreshAutomations()
    }

    override fun observeExecutionError(sessionId: String): Flow<String?> =
        flowRegistry.getOrCreate("automation:execError:$sessionId", InvalidateScopes.AUTOMATIONS) {
            client.get<StringValueDto>("/automations/execution-error/${enc(sessionId)}").value
        }

    override suspend fun recordRun(run: AutomationRun) = Unit
    override suspend fun deleteByAnchor(anchorId: String) = Unit
    override suspend fun sweepRuns(cutoff: Long) = Unit
}

internal class RemoteManualAutomation(
    private val client: RemoteHttpClient,
) : ManualAutomation {
    override suspend fun start(taskId: String, sessionId: String): String =
        client.post<AutomationManualRunDto, StringValueDto>(
            "/automations/${enc(taskId)}/run",
            AutomationManualRunDto(sessionId),
        ).value?.takeIf { it.isNotBlank() }
            ?: error("服务端未返回执行子会话 ID")
}

internal class RemoteAutomationResultNotices(
    private val stream: ServerEventStream,
) : AutomationResultNotices {
    override val updatedSessions: Flow<String> = stream.events.mapNotNull { env ->
        val ev = env.event as? ServerEvent.Invalidate ?: return@mapNotNull null
        ev.id?.takeIf { ev.scope == InvalidateScopes.AUTOMATION_DELIVERIES && it.isNotBlank() }
    }
}

internal class RemoteUsageStatsRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : UsageStatsRepository {
    internal val statsFlow: Flow<UsageStats> =
        remoteObservedFlow(
            stream,
            InvalidateScopes.MESSAGES,
            InvalidateScopes.SESSIONS,
            InvalidateScopes.MODELS,
            InvalidateScopes.PROVIDERS,
        ) { load() }

    override suspend fun load(): UsageStats = client.get("/stats/usage")

    override fun observe(): Flow<UsageStats> = statsFlow
}

internal class RemoteStorageStatsRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : StorageStatsRepository {
    private val statsFlow: Flow<StorageStats> =
        remoteObservedFlow(
            stream,
            InvalidateScopes.ALL,
            InvalidateScopes.MESSAGES,
            InvalidateScopes.SESSIONS,
            InvalidateScopes.MEDIA,
            InvalidateScopes.KNOWLEDGE,
            InvalidateScopes.MEMORY,
            InvalidateScopes.CONTAINERS,
            InvalidateScopes.IMAGE_GEN,
            InvalidateScopes.VIDEO_GEN,
        ) { computeStats() }
    override fun observeStats(): Flow<StorageStats> = statsFlow
    override suspend fun computeStats(): StorageStats = client.get("/stats/storage")
}
