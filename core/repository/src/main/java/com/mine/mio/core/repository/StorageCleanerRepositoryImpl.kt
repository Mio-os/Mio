package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AssistantDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.repository.OrphanCategoryReport
import com.mine.mio.core.domain.repository.OrphanCleanResult
import com.mine.mio.core.domain.repository.OrphanScanReport
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryScopeType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// 数据详情页手动孤儿扫描与清理实现：
// 铁律：只扫「已失主硬连接与过期临时暂存」，绝不触碰任何软引用资产（workenv/envs、knowledge.db、GLOBAL 记忆、skills、有效插件）。
class StorageCleanerRepositoryImpl(
    private val filesDir: File,
    private val sessionDao: SessionDao,
    private val assistantDao: AssistantDao,
    private val messagePartDao: MessagePartDao,
    private val memory: MemoryRepository,
    private val imageCleaner: PrivateImageCleaner,
    private val isOwnedGalleryImage: suspend (File) -> Boolean = { false },
    private val graceMs: Long = DEFAULT_GRACE_MS,
) : StorageCleanerRepository {

    private data class Snapshot(
        val filesByCategory: Map<OrphanCategory, List<File>>,
        val orphanMemoryScopes: List<Pair<MemoryScope, Pair<Int, Long>>>,
    )

    override suspend fun scanOrphans(): OrphanScanReport = withContext(Dispatchers.IO) {
        if (MaintenanceGate.isActive()) return@withContext OrphanScanReport(emptyList())
        val snap = collectSnapshot()
        val reports = OrphanCategory.entries.mapNotNull { cat ->
            if (cat == OrphanCategory.ORPHAN_MEMORY) {
                val count = snap.orphanMemoryScopes.sumOf { it.second.first }
                val bytes = snap.orphanMemoryScopes.sumOf { it.second.second }
                if (count > 0) OrphanCategoryReport(cat, count, bytes) else null
            } else {
                val files = snap.filesByCategory[cat].orEmpty()
                if (files.isNotEmpty()) OrphanCategoryReport(cat, files.size, files.sumOf(::fileTreeSize)) else null
            }
        }
        OrphanScanReport(reports)
    }

    override suspend fun cleanOrphans(categories: Set<OrphanCategory>): OrphanCleanResult = withContext(Dispatchers.IO) {
        if (MaintenanceGate.isActive() || categories.isEmpty()) return@withContext OrphanCleanResult(0, 0L)
        val snap = collectSnapshot()
        var deleted = 0
        var freed = 0L

        categories.forEach { cat ->
            if (cat == OrphanCategory.ORPHAN_MEMORY) {
                snap.orphanMemoryScopes.forEach { (scope, stats) ->
                    runCatching {
                        memory.deleteScopeFiles(scope)
                        deleted += stats.first
                        freed += stats.second
                    }
                }
            } else {
                snap.filesByCategory[cat].orEmpty().forEach { target ->
                    val size = fileTreeSize(target)
                    val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
                    if (ok) {
                        deleted++
                        freed += size
                    }
                }
            }
        }
        OrphanCleanResult(deleted, freed)
    }

    private suspend fun collectSnapshot(): Snapshot {
        val now = System.currentTimeMillis()
        val cutoff = now - graceMs
        val tempCutoff = now - TEMP_GRACE_MS
        val liveSessions = sessionDao.allSessionIds().toHashSet()
        val liveAssistants = assistantDao.getAll().mapTo(hashSetOf()) { it.id }

        val map = LinkedHashMap<OrphanCategory, List<File>>()
        map[OrphanCategory.SESSION_LOGS] = findOrphanSessionLogsAndBlobs(liveSessions, cutoff)
        map[OrphanCategory.MEDIA_HARD_LINKS] = findOrphanAvatarsAndBackgrounds(cutoff)
        map[OrphanCategory.UPLOAD_ATTACHMENTS] = findOrphanUploads(cutoff)
        map[OrphanCategory.SESSION_AUX_FILES] = findOrphanSessionAuxFiles(liveSessions, cutoff)
        map[OrphanCategory.PLUGIN_RESIDUES] = findPluginResidues(tempCutoff)
        map[OrphanCategory.TEMP_DOWNLOADS] = findTempDownloads(tempCutoff)

        val orphanMemory = findOrphanMemoryScopes(liveSessions, liveAssistants)
        return Snapshot(map, orphanMemory)
    }

    private fun findOrphanSessionLogsAndBlobs(liveSessions: Set<String>, cutoff: Long): List<File> {
        val logDir = File(filesDir, "session-log")
        if (!logDir.isDirectory) return emptyList()
        val orphanLogs = mutableListOf<File>()
        val survivingLogs = mutableListOf<File>()
        logDir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") && f.name != "runs.jsonl" }?.forEach { file ->
            val sid = sessionIdFromJsonl(file.name)
            if (sid != null && sid !in liveSessions && file.lastModified() < cutoff) {
                orphanLogs += file
            } else {
                survivingLogs += file
            }
        }
        val blobsDir = File(logDir, "blobs")
        val orphanBlobs = if (blobsDir.isDirectory) {
            val referencedHashes = collectReferencedBlobHashes(survivingLogs)
            blobsDir.listFiles { f ->
                f.isFile && f.lastModified() < cutoff && blobHashOf(f.name) !in referencedHashes
            }?.toList().orEmpty()
        } else {
            emptyList()
        }
        return orphanLogs + orphanBlobs
    }

    private suspend fun findOrphanAvatarsAndBackgrounds(cutoff: Long): List<File> {
        val referenced = imageCleaner.referencedCanonicalPaths()
        return listOf(PrivateImageCleaner.AVATARS_DIR, PrivateImageCleaner.BACKGROUNDS_DIR).flatMap { sub ->
            val dir = File(filesDir, sub)
            if (!dir.isDirectory) emptyList()
            else dir.listFiles { f ->
                f.isFile && f.lastModified() < cutoff &&
                    runCatching { f.canonicalPath }.getOrNull() !in referenced
            }?.toList().orEmpty()
        }
    }

    private suspend fun findOrphanUploads(cutoff: Long): List<File> {
        val dir = File(filesDir, AttachmentRepository.UploadDirName)
        if (!dir.isDirectory) return emptyList()
        val referenced = HashSet<String>()
        messagePartDao.loadAllAttachmentPaths(listOf("image", "document")).forEach { url ->
            AttachmentPaths.localPathOf(url)
                ?.let { runCatching { File(it).canonicalPath }.getOrNull() }
                ?.let(referenced::add)
        }
        return dir.listFiles().orEmpty().filter { f ->
            f.isFile &&
                f.lastModified() < cutoff &&
                runCatching { f.canonicalPath }.getOrNull() !in referenced &&
                !isOwnedGalleryImage(f)
        }
    }

    private fun findOrphanSessionAuxFiles(liveSessions: Set<String>, cutoff: Long): List<File> = buildList {
        scanBySuffix(File(filesDir, "todo"), ".json", liveSessions, cutoff, this)
        scanBySuffix(File(filesDir, "session-log/inbox"), ".inbox.json", liveSessions, cutoff, this)
        scanBySuffix(File(filesDir, "session-log/goals"), ".goal.json", liveSessions, cutoff, this)
        val interventions = File(filesDir, "session-log/interventions")
        if (interventions.isDirectory) {
            interventions.listFiles { f ->
                val sid = f.name.substringBefore('.')
                sid.isNotBlank() && sid !in liveSessions && f.lastModified() < cutoff
            }?.let { addAll(it) }
        }
    }

    private fun scanBySuffix(
        dir: File,
        suffix: String,
        liveSessions: Set<String>,
        cutoff: Long,
        out: MutableList<File>,
    ) {
        if (!dir.isDirectory) return
        dir.listFiles { f ->
            f.isFile && f.name.endsWith(suffix) && f.lastModified() < cutoff &&
                f.name.removeSuffix(suffix) !in liveSessions
        }?.let { out.addAll(it) }
    }

    private fun findPluginResidues(tempCutoff: Long): List<File> = buildList {
        val pluginsRoot = File(filesDir, "plugins")
        val dataRoot = File(pluginsRoot, ".data")
        if (dataRoot.isDirectory) {
            dataRoot.listFiles { f -> f.isDirectory }?.forEach { dataDir ->
                if (!File(pluginsRoot, dataDir.name).isDirectory) add(dataDir)
            }
        }
        val stagingRoot = File(filesDir, "plugin-staging")
        if (stagingRoot.isDirectory) {
            stagingRoot.listFiles { f -> f.lastModified() < tempCutoff }?.let { addAll(it) }
        }
        val legacyRoutes = File(filesDir, "channel-routes.json")
        if (legacyRoutes.isFile) add(legacyRoutes)
    }

    private fun findTempDownloads(tempCutoff: Long): List<File> {
        val tmp = File(filesDir, "workenv/tmp")
        if (!tmp.isDirectory) return emptyList()
        return tmp.listFiles { f -> f.lastModified() < tempCutoff }?.toList().orEmpty()
    }

    private suspend fun findOrphanMemoryScopes(
        liveSessions: Set<String>,
        liveAssistants: Set<String>,
    ): List<Pair<MemoryScope, Pair<Int, Long>>> =
        memory.listNonGlobalScopes().mapNotNull { scope ->
            val isOrphan = when (scope.type) {
                MemoryScopeType.SESSION -> scope.id !in liveSessions
                MemoryScopeType.ASSISTANT -> scope.id !in liveAssistants
                MemoryScopeType.GLOBAL -> false
            }
            if (!isOrphan) return@mapNotNull null
            val files = memory.getFiles(scope)
            if (files.isEmpty()) return@mapNotNull null
            val bytes = files.sumOf { it.content.toByteArray(Charsets.UTF_8).size.toLong() }
            scope to (files.size to bytes)
        }

    private fun sessionIdFromJsonl(name: String): String? {
        val base = name.removeSuffix(".jsonl")
        if (base.isBlank()) return null
        val dot = base.lastIndexOf('.')
        return if (dot > 0 && base.substring(dot + 1).toIntOrNull() != null) base.substring(0, dot) else base
    }

    private fun blobHashOf(name: String): String = name.removeSuffix(".gz").removeSuffix(".json")

    private fun collectReferencedBlobHashes(logs: List<File>): Set<String> {
        val hashes = HashSet<String>()
        logs.forEach { file ->
            runCatching {
                file.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        HASH_REGEX.findAll(line).forEach { m -> hashes.add(m.groupValues[1]) }
                    }
                }
            }
        }
        return hashes
    }

    private fun fileTreeSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    companion object {
        private val HASH_REGEX = Regex("\"hash\"\\s*:\\s*\"([a-fA-F0-9]{8,128})\"")
        private const val DEFAULT_GRACE_MS = 60_000L
        private const val TEMP_GRACE_MS = 10 * 60_000L
    }
}
