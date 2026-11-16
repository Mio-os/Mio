package com.mine.minechat.core.knowledge.search.ann

import com.mine.minechat.core.knowledge.dao.ChunkVectorRow
import com.mine.minechat.core.knowledge.search.EmbeddingCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest

internal data class VectorBucket(val kbId: String, val model: String, val dimensions: Int)

// SQLite 持有原始向量。这里只管理可重建文件和一个热 mmap 句柄。
internal class AnnIndexStore(
    private val root: File,
    private val databaseIdentity: () -> String?,
    private val engine: AnnEngine = USearchEngine,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private data class Key(val bucket: VectorBucket, val identity: String)
    private data class Mapping(val key: Key, val index: AnnIndex)

    private val lock = Mutex()
    private val buildLock = Mutex()
    private val pending = mutableMapOf<Key, Job>()
    private val failed = mutableSetOf<Key>()
    private var mapped: Mapping? = null
    private var activeIdentity: String? = null

    // 删除旧文件在 DB 写之前完成。持锁直到 DB 提交，构建发布无法跨越写入。
    suspend fun <T> mutate(kbId: String, write: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            invalidate(kbId)
            write()
        }
    }

    suspend fun recall(
        bucket: VectorBucket,
        count: Int,
        query: FloatArray,
        limit: Int,
        page: suspend (Long) -> List<ChunkVectorRow>,
    ): LongArray? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!engine.available) return@withLock null
            val identity = databaseIdentity() ?: return@withLock null
            val key = Key(bucket, identity)
            try {
                syncIdentity(identity)
                if (key in failed) return@withLock null
                val index = open(key, count)
                if (index != null) return@withLock index.search(query, limit)
                if (key !in pending) pending[key] = scope.launch { build(key, count, page) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 当前代失效或载入失败，本次搜索按 SQLite 精确扫描。
                failed.add(key)
                if (mapped?.key == key) closeMapping()
            }
            null
        }
    }

    private fun syncIdentity(identity: String) {
        if (identity == activeIdentity) return
        closeMapping()
        pending.values.forEach(Job::cancel)
        pending.clear()
        failed.clear()
        Files.createDirectories(root.toPath())
        files().filterNot { it.name.endsWith("-$FORMAT-$identity.ann") }.forEach { Files.deleteIfExists(it.toPath()) }
        activeIdentity = identity
    }

    private fun invalidate(kbId: String) {
        if (mapped?.key?.bucket?.kbId == kbId) closeMapping()
        val oldJobs = pending.keys.filter { it.bucket.kbId == kbId }
        oldJobs.forEach { pending.remove(it)?.cancel() }
        failed.removeAll { it.bucket.kbId == kbId }
        val existing = files()
        if (existing.isNotEmpty()) {
            val prefix = bucketPrefix(kbId)
            existing.filter { it.name.startsWith(prefix) }.forEach { Files.deleteIfExists(it.toPath()) }
        }
    }

    private fun open(key: Key, count: Int): AnnIndex? {
        mapped?.takeIf { it.key == key && it.index.size == count }?.let { return it.index }
        closeMapping()
        val file = file(key)
        if (!file.isFile) return null
        try {
            val index = engine.open(file, key.bucket.dimensions)
            try {
                if (index.size == count) {
                    mapped = Mapping(key, index)
                    return index
                }
            } finally {
                if (mapped?.index !== index) index.close()
            }
        } catch (_: IllegalStateException) {
            // 破损或不兼容的缓存按缺失处理，后台可重建。
        }
        Files.deleteIfExists(file.toPath())
        return null
    }

    private fun closeMapping() {
        val index = mapped?.index
        mapped = null
        index?.close()
    }

    private suspend fun build(key: Key, count: Int, page: suspend (Long) -> List<ChunkVectorRow>) {
        val job = currentCoroutineContext()[Job]
        try {
            buildLock.withLock {
                engine.create(key.bucket.dimensions, count).use { index ->
                    var cursor = Long.MIN_VALUE
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val rows = page(cursor)
                        if (rows.isEmpty()) break
                        for (row in rows) {
                            index.add(row.rowId, EmbeddingCodec.decode(row.embedding))
                        }
                        cursor = rows.last().rowId
                    }
                    lock.withLock {
                        if (pending[key] === job) {
                            if (databaseIdentity() == key.identity && index.size == count) publish(key, index)
                            pending.remove(key)
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            lock.withLock {
                if (pending[key] === job) {
                    pending.remove(key)
                    failed.add(key)
                }
            }
        }
    }

    private fun publish(key: Key, index: AnnIndex) {
        Files.createDirectories(root.toPath())
        val file = file(key)
        val temporary = File(root, "${file.name}.building")
        try {
            index.save(temporary)
            val prefix = bucketPrefix(key.bucket.kbId)
            if (mapped?.key?.bucket?.kbId == key.bucket.kbId) closeMapping()
            files().filter { it.name.startsWith(prefix) && it.extension == "ann" }
                .forEach { Files.deleteIfExists(it.toPath()) }
            Files.move(temporary.toPath(), file.toPath(), ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary.toPath())
        }
    }

    private fun files(): List<File> = root.listFiles()?.toList().orEmpty()

    private fun file(key: Key): File {
        val bucket = key.bucket
        val model = digest(bucket.model)
        return File(root, "${bucketPrefix(bucket.kbId)}$model-${bucket.dimensions}-$FORMAT-${key.identity}.ann")
    }

    private fun bucketPrefix(kbId: String) = "${digest(kbId)}-"

    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val FORMAT = "usearch-2.26.6-f16-v1"
    }
}
