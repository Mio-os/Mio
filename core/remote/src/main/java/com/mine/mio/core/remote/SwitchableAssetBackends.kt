@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mine.mio.core.remote

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.automation.AutomationResultNotices
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.FlowExecutionRepository
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.FlowExecution
import com.mine.mio.core.model.FlowExecutionStatus
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.FlowNodeProgress
import com.mine.mio.core.model.FlowTaskExecution
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.WorkEnvExtension
import com.mine.mio.core.model.WorldBook
import java.io.File
import java.io.OutputStream
import kotlin.reflect.KProperty1
import kotlinx.coroutines.flow.flatMapLatest

class SwitchableWorkEnvRepository(private val router: BackendRouter) : WorkEnvRepository {
    override val workEnvs = router.activeBackend.flatMapLatest { it.workEnvs.workEnvs }
    override suspend fun getById(id: String) = router.current.workEnvs.getById(id)
    override suspend fun create(name: String) = router.current.workEnvs.create(name)
    override suspend fun createHost(name: String, hostPath: String, directAccess: Boolean) =
        router.current.workEnvs.createHost(name, hostPath, directAccess)
    override suspend fun rename(id: String, name: String) = router.current.workEnvs.rename(id, name)
    override suspend fun delete(id: String) = router.current.workEnvs.delete(id)
    override suspend fun extension(id: String) = router.current.workEnvs.extension(id)
    override suspend fun setExtension(id: String, extension: WorkEnvExtension) = router.current.workEnvs.setExtension(id, extension)
    override suspend fun resolveWorkDirectory(id: String, path: String) = router.current.workEnvs.resolveWorkDirectory(id, path)
    override suspend fun browseRoots(workenvId: String) = router.current.workEnvs.browseRoots(workenvId)
    override suspend fun listDirectories(workenvId: String, path: String) =
        router.current.workEnvs.listDirectories(workenvId, path)
    override suspend fun createDirectory(workenvId: String, parentPath: String, name: String) =
        router.current.workEnvs.createDirectory(workenvId, parentPath, name)
}

class SwitchableWorkspaceRebinder(
    private val router: BackendRouter,
    private val local: WorkspaceRebinder,
) : WorkspaceRebinder {
    override suspend fun bind(sessionId: String, workspaceId: String, projectContext: Boolean) {
        val backend = router.current
        if (!backend.isRemote) {
            local.bind(sessionId, workspaceId, projectContext)
            return
        }
        val session = backend.sessions.getById(sessionId) ?: return
        val inherited = session.config
            ?: backend.assistants.getById(session.assistantId)?.let(SessionConfig::of)
            ?: SessionConfig()
        val enabled = workspaceId.isNotBlank() && projectContext
        if (inherited.workenvId == workspaceId && inherited.workspaceContext == enabled) return
        backend.sessions.updateConfig(sessionId) { cfg ->
            val current = cfg ?: inherited
            current.copy(
                workenvId = workspaceId,
                workspaceCwd = if (current.workenvId == workspaceId) current.workspaceCwd else "",
                workspaceContext = enabled,
                workspaceBindingId = java.util.UUID.randomUUID().toString(),
            )
        }
    }

    override suspend fun changeDirectory(sessionId: String, workspaceId: String, path: String): Boolean {
        val backend = router.current
        if (!backend.isRemote) {
            return local.changeDirectory(sessionId, workspaceId, path)
        }
        val session = backend.sessions.getById(sessionId) ?: return false
        val inherited = session.config
            ?: backend.assistants.getById(session.assistantId)?.let(SessionConfig::of)
            ?: SessionConfig()
        if (inherited.workenvId != workspaceId) return false
        val directory = if (path.isBlank()) {
            ""
        } else {
            backend.workEnvs.resolveWorkDirectory(workspaceId, path) ?: return false
        }
        if (inherited.workspaceCwd == directory) return true
        backend.sessions.updateConfig(sessionId) { cfg ->
            (cfg ?: inherited).copy(workspaceCwd = directory)
        }
        return true
    }
}

class SwitchableWorkEnvFileRepository(private val router: BackendRouter) : WorkEnvFileRepository {
    override suspend fun listDir(envId: String, relPath: String) = router.current.workEnvFiles.listDir(envId, relPath)
    override suspend fun exportTo(envId: String, relPath: String, dest: File) = router.current.workEnvFiles.exportTo(envId, relPath, dest)
    override suspend fun readText(envId: String, relPath: String, maxBytes: Int) = router.current.workEnvFiles.readText(envId, relPath, maxBytes)
    override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray) =
        router.current.workEnvFiles.importFile(envId, relDir, name, bytes)
    override suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean) =
        router.current.workEnvFiles.createEntry(envId, relDir, name, isDirectory)
    override suspend fun delete(envId: String, relPath: String) = router.current.workEnvFiles.delete(envId, relPath)
    override suspend fun writeText(envId: String, relPath: String, content: String, encodingName: String) =
        router.current.workEnvFiles.writeText(envId, relPath, content, encodingName)
    override suspend fun openWindowed(envId: String, relPath: String) = router.current.workEnvFiles.openWindowed(envId, relPath)
    override suspend fun exportZip(envId: String) = router.current.workEnvFiles.exportZip(envId)
    override suspend fun stats(envId: String) = router.current.workEnvFiles.stats(envId)
    override suspend fun capabilities() = router.current.workEnvFiles.capabilities()
}

class SwitchableKnowledgeBaseRepository(private val router: BackendRouter) : KnowledgeBaseRepository {
    override val knowledgeBases = router.activeBackend.flatMapLatest { it.knowledgeBases.knowledgeBases }
    override suspend fun getById(id: String) = router.current.knowledgeBases.getById(id)
    override suspend fun upsert(knowledgeBase: KnowledgeBase) = router.current.knowledgeBases.upsert(knowledgeBase)
    override suspend fun delete(id: String) = router.current.knowledgeBases.delete(id)
}

class SwitchableKnowledgeIndexRepository(private val router: BackendRouter) : KnowledgeIndexRepository {
    override fun documents(kbId: String) = router.activeBackend.flatMapLatest { it.knowledgeIndex.documents(kbId) }
    override suspend fun readDocumentSource(docId: String) = router.current.knowledgeIndex.readDocumentSource(docId)
    override suspend fun renameDocument(docId: String, name: String) = router.current.knowledgeIndex.renameDocument(docId, name)
    override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) =
        router.current.knowledgeIndex.importFile(kbId, fileName, mime, bytes)
    override suspend fun retryDocument(docId: String) = router.current.knowledgeIndex.retryDocument(docId)
    override suspend fun deleteDocument(docId: String) = router.current.knowledgeIndex.deleteDocument(docId)
    override suspend fun search(kbId: String, query: String) = router.current.knowledgeIndex.search(kbId, query)
    override suspend fun rebuild(kbId: String) = router.current.knowledgeIndex.rebuild(kbId)
    override suspend fun staleCount(kbId: String) = router.current.knowledgeIndex.staleCount(kbId)
}

class SwitchableMemoryRepository(private val router: BackendRouter) : MemoryRepository {
    override fun filesFlow(scope: MemoryScope) = router.activeBackend.flatMapLatest { it.memory.filesFlow(scope) }
    override suspend fun getFiles(scope: MemoryScope) = router.current.memory.getFiles(scope)
    override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String) = router.current.memory.getFile(scope, category, name)
    override suspend fun writeFile(scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?) =
        router.current.memory.writeFile(scope, category, name, content, ifVersion)
    override suspend fun replaceInFile(scope: MemoryScope, category: MemoryCategory, name: String, oldStr: String, newStr: String, ifVersion: String?) =
        router.current.memory.replaceInFile(scope, category, name, oldStr, newStr, ifVersion)
    override suspend fun appendToFile(scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?) =
        router.current.memory.appendToFile(scope, category, name, line, ifVersion)
    override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?) =
        router.current.memory.deleteFile(scope, category, name, ifVersion)
    override suspend fun updateFileFields(scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String, aliases: List<String>, body: String) =
        router.current.memory.updateFileFields(scope, category, name, newName, description, aliases, body)
    override suspend fun deleteScopeFiles(scope: MemoryScope) = router.current.memory.deleteScopeFiles(scope)
    override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean) =
        router.current.memory.setPinned(scope, category, name, pinned)
    override suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>) =
        router.current.memory.reorder(scope, category, orderedNames)
    override suspend fun deleteSessionMemory(sessionId: String) = router.current.memory.deleteSessionMemory(sessionId)
    override suspend fun listNonGlobalScopes() = router.current.memory.listNonGlobalScopes()
}

class SwitchablePresetRepository(private val router: BackendRouter) : PresetRepository {
    override val presets = router.activeBackend.flatMapLatest { it.presets.presets }
    override suspend fun getById(id: String) = router.current.presets.getById(id)
    override suspend fun upsert(preset: TavernPreset) = router.current.presets.upsert(preset)
    override suspend fun delete(id: String) = router.current.presets.delete(id)
}

class SwitchableWorldBookRepository(private val router: BackendRouter) : WorldBookRepository {
    override val globalWorldBooks = router.activeBackend.flatMapLatest { it.worldBooks.globalWorldBooks }
    override fun observePrivateForAssistant(assistantId: String) =
        router.activeBackend.flatMapLatest { it.worldBooks.observePrivateForAssistant(assistantId) }
    override suspend fun ensurePrivateBook(assistantId: String) = router.current.worldBooks.ensurePrivateBook(assistantId)
    override suspend fun getById(id: String) = router.current.worldBooks.getById(id)
    override suspend fun getByIds(ids: List<String>) = router.current.worldBooks.getByIds(ids)
    override suspend fun getPrivateForAssistant(assistantId: String) = router.current.worldBooks.getPrivateForAssistant(assistantId)
    override suspend fun upsert(worldBook: WorldBook) = router.current.worldBooks.upsert(worldBook)
    override suspend fun delete(id: String) = router.current.worldBooks.delete(id)
}

class SwitchableRegexRepository(private val router: BackendRouter) : RegexRepository {
    override val globalScripts = router.activeBackend.flatMapLatest { it.regexes.globalScripts }
    override fun observeByOwner(assistantId: String) = router.activeBackend.flatMapLatest { it.regexes.observeByOwner(assistantId) }
    override fun observeByPreset(presetId: String) = router.activeBackend.flatMapLatest { it.regexes.observeByPreset(presetId) }
    override fun observeByGroup(groupId: String) = router.activeBackend.flatMapLatest { it.regexes.observeByGroup(groupId) }
    override suspend fun getByPreset(presetId: String) = router.current.regexes.getByPreset(presetId)
    override suspend fun getById(id: String) = router.current.regexes.getById(id)
    override suspend fun getByIds(ids: List<String>) = router.current.regexes.getByIds(ids)
    override suspend fun getPrivateForAssistant(assistantId: String) = router.current.regexes.getPrivateForAssistant(assistantId)
    override suspend fun upsert(script: RegexScript) = router.current.regexes.upsert(script)
    override suspend fun delete(id: String) = router.current.regexes.delete(id)
}

class SwitchableRegexGroupRepository(private val router: BackendRouter) : RegexGroupRepository {
    override val groupsWithCount = router.activeBackend.flatMapLatest { it.regexGroups.groupsWithCount }
    override suspend fun getById(id: String) = router.current.regexGroups.getById(id)
    override suspend fun create(name: String) = router.current.regexGroups.create(name)
    override suspend fun rename(id: String, name: String) = router.current.regexGroups.rename(id, name)
    override suspend fun delete(id: String) = router.current.regexGroups.delete(id)
}

class SwitchableSkillRepository(private val router: BackendRouter) : SkillRepository {
    override suspend fun list() = router.current.skills.list()
    override suspend fun create(name: String) = router.current.skills.create(name)
    override fun skillMdTemplate(skillName: String) = router.current.skills.skillMdTemplate(skillName)
    override suspend fun delete(name: String) = router.current.skills.delete(name)
    override suspend fun tree(name: String, relPath: String) = router.current.skills.tree(name, relPath)
    override suspend fun readText(name: String, relPath: String) = router.current.skills.readText(name, relPath)
    override suspend fun writeText(name: String, relPath: String, content: String) = router.current.skills.writeText(name, relPath, content)
    override suspend fun createFolder(name: String, relPath: String) = router.current.skills.createFolder(name, relPath)
    override suspend fun deleteEntry(name: String, relPath: String) = router.current.skills.deleteEntry(name, relPath)
    override val errorMessage: String? get() = router.current.skills.errorMessage
    override suspend fun listBundled() = router.current.skills.listBundled()
    override suspend fun readBundled(id: String) = router.current.skills.readBundled(id)
}

class SwitchableMcpServerRepository(private val router: BackendRouter) : McpServerRepository {
    override val servers = router.activeBackend.flatMapLatest { it.mcpServers.servers }
    override suspend fun getById(id: String) = router.current.mcpServers.getById(id)
    override suspend fun upsert(server: McpServer) = router.current.mcpServers.upsert(server)
    override suspend fun delete(id: String) = router.current.mcpServers.delete(id)
}

class SwitchableFlowRepository(private val router: BackendRouter) : FlowRepository {
    override val flows = router.activeBackend.flatMapLatest { it.flows.flows }
    override suspend fun getById(id: String) = router.current.flows.getById(id)
    override suspend fun save(graph: FlowGraph) = router.current.flows.save(graph)
    override suspend fun delete(id: String) = router.current.flows.delete(id)
}

class SwitchableFlowExecutionRepository(private val router: BackendRouter) : FlowExecutionRepository {
    override fun observe(sessionId: String) = router.activeBackend.flatMapLatest { it.flowExecutions.observe(sessionId) }
    override suspend fun begin(execution: FlowExecution) = router.current.flowExecutions.begin(execution)
    override suspend fun node(runId: String, progress: FlowNodeProgress) = router.current.flowExecutions.node(runId, progress)
    override suspend fun task(runId: String, task: FlowTaskExecution) = router.current.flowExecutions.task(runId, task)
    override suspend fun finish(runId: String, status: FlowExecutionStatus, error: String?) = router.current.flowExecutions.finish(runId, status, error)
    override suspend fun delete(runId: String) = router.current.flowExecutions.delete(runId)
}

class SwitchableAutomationRepository(private val router: BackendRouter) : AutomationRepository {
    override val tasks = router.activeBackend.flatMapLatest { it.automations.tasks }
    override suspend fun getById(id: String) = router.current.automations.getById(id)
    override suspend fun upsert(task: AutomationTask) = router.current.automations.upsert(task)
    override fun observeConfigBase(anchorType: String, anchorId: String) =
        router.activeBackend.flatMapLatest { it.automations.observeConfigBase(anchorType, anchorId) }
    override suspend fun createWithBindings(task: AutomationTask, overrides: AgentConfigOverrides, sessionAssistantId: String?) =
        router.current.automations.createWithBindings(task, overrides, sessionAssistantId)
    override suspend fun copyTask(id: String, title: String) = router.current.automations.copyTask(id, title)
    override suspend fun setScope(id: String, target: AutomationTarget) = router.current.automations.setScope(id, target)
    override suspend fun updateBinding(id: String, field: KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)?) =
        router.current.automations.updateBinding(id, field, transform)
    override suspend fun patchBindingField(id: String, fieldName: String, values: SessionConfig?) =
        router.current.automations.patchBindingField(id, fieldName, values)
    override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int) =
        router.current.automations.claimRounds(task, sessionId, turns, threshold)
    override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?) =
        router.current.automations.advanceSchedule(task, nextFireAt, firedAt)
    override suspend fun delete(id: String) = router.current.automations.delete(id)
    override fun observeExecutionError(sessionId: String) =
        router.activeBackend.flatMapLatest { it.automations.observeExecutionError(sessionId) }
    override suspend fun recordRun(run: AutomationRun) = router.current.automations.recordRun(run)
    override suspend fun deleteByAnchor(anchorId: String) = router.current.automations.deleteByAnchor(anchorId)
    override suspend fun sweepRuns(cutoff: Long) = router.current.automations.sweepRuns(cutoff)
}

class SwitchableManualAutomation(private val router: BackendRouter) : ManualAutomation {
    override suspend fun start(taskId: String, sessionId: String): String =
        router.current.manualAutomation.start(taskId, sessionId)
}

class SwitchableAutomationResultNotices(private val router: BackendRouter) : AutomationResultNotices {
    override val updatedSessions = router.activeBackend.flatMapLatest { it.automationResultNotices.updatedSessions }
}

class SwitchableMediaRepository(private val router: BackendRouter) : MediaRepository {
    override val settings get() = router.current.media.settings
    override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) =
        router.current.media.connectR2(endpoint, bucket, accessKey, secret)
    override suspend fun testConnection() = router.current.media.testConnection()
    override suspend fun setCloudOutput(enabled: Boolean) = router.current.media.setCloudOutput(enabled)
    override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String) =
        router.current.media.usesImageUrls(provider, modelKey, wireId)
    override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) =
        router.current.media.setImageUrls(provider, modelKey, wireId, enabled)
    override suspend fun outboundImageUrl(reference: String) = router.current.media.outboundImageUrl(reference)
    override suspend fun storeGeneratedImage(image: ImageBytes, description: String) = router.current.media.storeGeneratedImage(image, description)
    override suspend fun importImage(image: ImageBytes, name: String) = router.current.media.importImage(image, name)
    override suspend fun deleteImages(references: Set<String>) = router.current.media.deleteImages(references)
    override fun images() = router.activeBackend.flatMapLatest { it.media.images() }
    override suspend fun imageInfo(reference: String) = router.current.media.imageInfo(reference)
    override fun imageLink(reference: String) = router.activeBackend.flatMapLatest { it.media.imageLink(reference) }
    override suspend fun refreshImageLink(reference: String) = router.current.media.refreshImageLink(reference)
    override suspend fun previewUrl(reference: String) = router.current.media.previewUrl(reference)
    override suspend fun localCopy(reference: String) = router.current.media.localCopy(reference)
    override suspend fun saveLocal(reference: String) = router.current.media.saveLocal(reference)
    override suspend fun restoreOriginal(reference: String, image: ImageBytes) = router.current.media.restoreOriginal(reference, image)
    override fun observeImageStorage() = router.activeBackend.flatMapLatest { it.media.observeImageStorage() }
    override suspend fun exportBase64(reference: String, destination: OutputStream) = router.current.media.exportBase64(reference, destination)
}

class SwitchableUsageStatsRepository(private val router: BackendRouter) : UsageStatsRepository {
    override suspend fun load() = router.current.usageStats.load()
    override fun observe() = router.activeBackend.flatMapLatest { it.usageStats.observe() }
}

class SwitchableStorageStatsRepository(private val router: BackendRouter) : StorageStatsRepository {
    override fun observeStats() = router.activeBackend.flatMapLatest { it.storageStats.observeStats() }
    override suspend fun computeStats() = router.current.storageStats.computeStats()
}
