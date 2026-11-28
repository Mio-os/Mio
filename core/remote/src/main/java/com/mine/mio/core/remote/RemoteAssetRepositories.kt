package com.mine.mio.core.remote

import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.repository.BundledSkill
import com.mine.mio.core.domain.repository.FlowExecutionRepository
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.ListSkillResult
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.FlowExecution
import com.mine.mio.core.model.FlowExecutionStatus
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.FlowNodeProgress
import com.mine.mio.core.model.FlowTaskExecution
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.StorageStats
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.UsageStats
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.model.WorkEnvExtension
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.model.WorkEnvStats
import com.mine.mio.core.model.WorldBook
import com.mine.mio.core.model.text.WindowedTextSource
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.BundledSkillDto
import com.mine.mio.core.server.api.CreateHostWorkEnvDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.SkillListDto
import com.mine.mio.core.server.api.SkillPathDto
import com.mine.mio.core.server.api.SkillTextWriteDto
import com.mine.mio.core.server.api.StringValueDto
import com.mine.mio.core.server.api.WorkEnvCreateEntryDto
import com.mine.mio.core.server.api.WorkEnvImportDto
import com.mine.mio.core.server.api.WorkEnvWriteTextDto
import java.io.File
import java.util.Base64
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

internal class RemoteWorkEnvRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : WorkEnvRepository {
    override val workEnvs: Flow<List<WorkEnv>> =
        remoteObservedFlow(stream, InvalidateScopes.WORKENV) { client.get("/workenvs") }
    override suspend fun getById(id: String): WorkEnv? = client.getOrNull("/workenvs/${enc(id)}")
    override suspend fun create(name: String): WorkEnv = client.post("/workenvs", NameDto(name))
    override suspend fun createHost(name: String, hostPath: String, directAccess: Boolean): WorkEnv =
        client.post("/workenvs/host", CreateHostWorkEnvDto(name, hostPath, directAccess))
    override suspend fun rename(id: String, name: String) {
        client.patch<NameDto, BoolResponseDto>("/workenvs/${enc(id)}/name", NameDto(name))
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/workenvs/${enc(id)}")
    }
    override suspend fun extension(id: String): WorkEnvExtension? = client.getOrNull("/workenvs/${enc(id)}/extension")
    override suspend fun setExtension(id: String, extension: WorkEnvExtension) {
        client.put<WorkEnvExtension, BoolResponseDto>("/workenvs/${enc(id)}/extension", extension)
    }
    override suspend fun resolveWorkDirectory(id: String, path: String): String? =
        client.get<StringValueDto>("/workenvs/${enc(id)}/resolve-dir?path=${enc(path)}").value
}

internal class RemoteWorkEnvFileRepository(
    private val client: RemoteHttpClient,
) : WorkEnvFileRepository {
    override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? =
        client.getOrNull("/workenvs/${enc(envId)}/files?path=${enc(relPath)}")
    override suspend fun exportTo(envId: String, relPath: String, dest: File): Boolean {
        val text = readText(envId, relPath) ?: return false
        dest.parentFile?.mkdirs()
        dest.writeText(text.text)
        return true
    }
    override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText? =
        client.getOrNull("/workenvs/${enc(envId)}/files/text?path=${enc(relPath)}&maxBytes=$maxBytes")
    override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? =
        client.post<WorkEnvImportDto, StringValueDto>(
            "/workenvs/${enc(envId)}/files/import",
            WorkEnvImportDto(relDir, name, Base64.getEncoder().encodeToString(bytes)),
        ).value
    override suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean): Boolean =
        client.post<WorkEnvCreateEntryDto, BoolResponseDto>(
            "/workenvs/${enc(envId)}/files/entry",
            WorkEnvCreateEntryDto(relDir, name, isDirectory),
        ).ok
    override suspend fun delete(envId: String, relPath: String): Boolean =
        client.delete<BoolResponseDto>("/workenvs/${enc(envId)}/files?path=${enc(relPath)}").ok
    override suspend fun writeText(envId: String, relPath: String, content: String, encodingName: String): Boolean =
        client.put<WorkEnvWriteTextDto, BoolResponseDto>(
            "/workenvs/${enc(envId)}/files/text",
            WorkEnvWriteTextDto(relPath, content, encodingName),
        ).ok
    override suspend fun openWindowed(envId: String, relPath: String): WindowedTextSource? = null
    override suspend fun exportZip(envId: String): ByteArray? = client.getBytesOrNull("/workenvs/${enc(envId)}/export-zip")
    override suspend fun stats(envId: String): WorkEnvStats = client.get("/workenvs/${enc(envId)}/stats")
    override suspend fun capabilities(): WorkEnvCapability = client.get("/workenvs/capabilities")
}

internal class RemotePresetRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : PresetRepository {
    override val presets: Flow<List<TavernPreset>> =
        remoteObservedFlow(stream, InvalidateScopes.PRESETS) { client.get("/presets") }
    override suspend fun getById(id: String): TavernPreset? = client.getOrNull("/presets/${enc(id)}")
    override suspend fun upsert(preset: TavernPreset) {
        client.put<TavernPreset, TavernPreset>("/presets/${enc(preset.id)}", preset)
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/presets/${enc(id)}")
    }
}

internal class RemoteWorldBookRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : WorldBookRepository {
    override val globalWorldBooks: Flow<List<WorldBook>> =
        remoteObservedFlow(stream, InvalidateScopes.WORLDBOOKS) { client.get("/worldbooks") }
    override suspend fun ensurePrivateBook(assistantId: String): String =
        client.postEmpty<StringValueDto>("/worldbooks/private/${enc(assistantId)}/ensure").value.orEmpty()
    override suspend fun getById(id: String): WorldBook? = client.getOrNull("/worldbooks/${enc(id)}")
    override suspend fun getByIds(ids: List<String>): List<WorldBook> = ids.mapNotNull { getById(it) }
    override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> =
        client.get("/worldbooks?assistantId=${enc(assistantId)}")
    override suspend fun upsert(worldBook: WorldBook) {
        client.put<WorldBook, WorldBook>("/worldbooks/${enc(worldBook.id)}", worldBook)
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/worldbooks/${enc(id)}")
    }
}

internal class RemoteRegexRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : RegexRepository {
    override val globalScripts: Flow<List<RegexScript>> =
        remoteObservedFlow(stream, InvalidateScopes.REGEX) { client.get("/regex") }
    override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> =
        remoteObservedFlow(stream, InvalidateScopes.REGEX) { getPrivateForAssistant(assistantId) }
    override fun observeByPreset(presetId: String): Flow<List<RegexScript>> =
        remoteObservedFlow(stream, InvalidateScopes.REGEX) { getByPreset(presetId) }
    override fun observeByGroup(groupId: String): Flow<List<RegexScript>> =
        remoteObservedFlow(stream, InvalidateScopes.REGEX) { client.get("/regex?groupId=${enc(groupId)}") }
    override suspend fun getByPreset(presetId: String): List<RegexScript> = client.get("/regex?presetId=${enc(presetId)}")
    override suspend fun getById(id: String): RegexScript? = client.getOrNull("/regex/${enc(id)}")
    override suspend fun getByIds(ids: List<String>): List<RegexScript> = ids.mapNotNull { getById(it) }
    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> =
        client.get("/regex?assistantId=${enc(assistantId)}")
    override suspend fun upsert(script: RegexScript) {
        client.put<RegexScript, RegexScript>("/regex/${enc(script.id)}", script)
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/regex/${enc(id)}")
    }
}

internal class RemoteRegexGroupRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : RegexGroupRepository {
    override val groupsWithCount: Flow<List<RegexGroup>> =
        remoteObservedFlow(stream, InvalidateScopes.REGEX) { client.get("/regex-groups") }
    override suspend fun getById(id: String): RegexGroup? =
        client.get<List<RegexGroup>>("/regex-groups").firstOrNull { it.id == id }
    override suspend fun create(name: String): String =
        client.post<NameDto, StringValueDto>("/regex-groups", NameDto(name)).value.orEmpty()
    override suspend fun rename(id: String, name: String) {
        client.patch<NameDto, BoolResponseDto>("/regex-groups/${enc(id)}/name", NameDto(name))
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/regex-groups/${enc(id)}")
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
    } catch (e: Throwable) {
        errorMessage = e.message
        ListSkillResult(emptyList(), e.message)
    }
    override suspend fun create(name: String): Boolean =
        runCatching { client.post<NameDto, BoolResponseDto>("/skills", NameDto(name)).ok }.getOrDefault(false)
    override fun skillMdTemplate(skillName: String): String = "---\nname: $skillName\ndescription: \"\"\n---\n"
    override suspend fun delete(name: String): Boolean =
        runCatching { client.delete<BoolResponseDto>("/skills/${enc(name)}").ok }.getOrDefault(false)
    override suspend fun tree(name: String, relPath: String): List<SkillFileEntry>? =
        client.getOrNull("/skills/${enc(name)}/tree?path=${enc(relPath)}")
    override suspend fun readText(name: String, relPath: String): String? =
        client.getOrNull<StringValueDto>("/skills/${enc(name)}/text?path=${enc(relPath)}")?.value
    override suspend fun writeText(name: String, relPath: String, content: String): Boolean =
        runCatching {
            client.put<SkillTextWriteDto, BoolResponseDto>("/skills/${enc(name)}/text", SkillTextWriteDto(relPath, content)).ok
        }.getOrDefault(false)
    override suspend fun createFolder(name: String, relPath: String): Boolean =
        runCatching {
            client.post<SkillPathDto, BoolResponseDto>("/skills/${enc(name)}/folder", SkillPathDto(relPath)).ok
        }.getOrDefault(false)
    override suspend fun deleteEntry(name: String, relPath: String): Boolean =
        runCatching {
            client.delete<BoolResponseDto>("/skills/${enc(name)}/entry?path=${enc(relPath)}").ok
        }.getOrDefault(false)
    override suspend fun listBundled(): List<BundledSkill> =
        runCatching {
            client.get<List<BundledSkillDto>>("/skills/bundled").map { BundledSkill(it.id, it.name, it.description, it.sourceLabel) }
        }.getOrDefault(emptyList())
    override suspend fun readBundled(id: String): String? =
        client.getOrNull<StringValueDto>("/skills/bundled/${enc(id)}")?.value
}

internal class RemoteMcpServerRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : McpServerRepository {
    override val servers: Flow<List<McpServer>> =
        remoteObservedFlow(stream, InvalidateScopes.MCP) { client.get("/mcp-servers") }
    override suspend fun getById(id: String): McpServer? = client.getOrNull("/mcp-servers/${enc(id)}")
    override suspend fun upsert(server: McpServer) {
        client.put<McpServer, McpServer>("/mcp-servers/${enc(server.id)}", server)
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/mcp-servers/${enc(id)}")
    }
}

internal class RemoteFlowRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : FlowRepository {
    override val flows: Flow<List<FlowGraph>> =
        remoteObservedFlow(stream, InvalidateScopes.FLOWS) { client.get("/flows") }
    override suspend fun getById(id: String): FlowGraph? = client.getOrNull("/flows/${enc(id)}")
    override suspend fun save(graph: FlowGraph) {
        client.put<FlowGraph, FlowGraph>("/flows/${enc(graph.id)}", graph)
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/flows/${enc(id)}")
    }
}

internal class RemoteFlowExecutionRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : FlowExecutionRepository {
    override fun observe(sessionId: String): Flow<List<FlowExecution>> =
        remoteObservedFlow(stream, InvalidateScopes.FLOWS) { client.get("/flows/executions/${enc(sessionId)}") }
    override suspend fun begin(execution: FlowExecution) = Unit
    override suspend fun node(runId: String, progress: FlowNodeProgress) = Unit
    override suspend fun task(runId: String, task: FlowTaskExecution) = Unit
    override suspend fun finish(runId: String, status: FlowExecutionStatus, error: String?) = Unit
    override suspend fun delete(runId: String) = Unit
}

internal class RemoteAutomationRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : AutomationRepository {
    override val tasks: Flow<List<AutomationTask>> =
        remoteObservedFlow(stream, InvalidateScopes.AUTOMATIONS) { client.get("/automations") }
    override suspend fun getById(id: String): AutomationTask? = client.getOrNull("/automations/${enc(id)}")
    override suspend fun upsert(task: AutomationTask) {
        client.put<AutomationTask, AutomationTask>("/automations/${enc(task.id)}", task)
    }
    override fun observeConfigBase(anchorType: String, anchorId: String): Flow<AgentConfigBaseline?> = flowOf(null)
    override suspend fun createWithBindings(task: AutomationTask, overrides: AgentConfigOverrides, sessionAssistantId: String?): AutomationCreateResult {
        upsert(task)
        return AutomationCreateResult.CREATED
    }
    override suspend fun copyTask(id: String, title: String) {
        val src = getById(id) ?: return
        upsert(src.copy(id = java.util.UUID.randomUUID().toString(), title = title, enabled = false))
    }
    override suspend fun setScope(id: String, target: AutomationTarget): AutomationScopeResult = AutomationScopeResult.APPLIED
    override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int) = false
    override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?) = false
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/automations/${enc(id)}")
    }
    override fun observeExecutionError(sessionId: String): Flow<String?> = flowOf(null)
    override suspend fun recordRun(run: AutomationRun) = Unit
    override suspend fun deleteByAnchor(anchorId: String) = Unit
    override suspend fun sweepRuns(cutoff: Long) = Unit
}

internal class RemoteUsageStatsRepository(private val client: RemoteHttpClient) : UsageStatsRepository {
    override suspend fun load(): UsageStats = client.get("/stats/usage")
}

internal class RemoteStorageStatsRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : StorageStatsRepository {
    override fun observeStats(): Flow<StorageStats> =
        remoteObservedFlow(stream, InvalidateScopes.ALL) { computeStats() }
    override suspend fun computeStats(): StorageStats = client.get("/stats/storage")
}
