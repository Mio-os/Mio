package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.NodeBackgroundRepository
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.NodeBackgroundSlot
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NodeBackgroundDto
import com.mine.mio.core.server.api.NodeBackgroundPatchDto
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class RemoteNodeBackgroundRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val cacheDir: File,
    diskSlot: SwrDiskSlot<NodeBackground>? = null,
) : NodeBackgroundRepository {
    private data class CachedSlot(val version: String = "", val path: String = "")

    private val landscapeMutex = Mutex()
    private val portraitMutex = Mutex()
    private val stateCommitLock = Mutex()
    private val cachedLandscape = AtomicReference(CachedSlot())
    private val cachedPortrait = AtomicReference(CachedSlot())
    private val highestSeenUpdatedAt = AtomicLong(0L)

    internal val backgroundFlow: RemoteCachedFlow<NodeBackground> =
        remoteObservedFlow(stream, InvalidateScopes.NODE_BACKGROUND, diskSlot = diskSlot) {
            val dto: NodeBackgroundDto = client.get("/node-background")
            // 立即推进高水位，拦截任何迟到（含初始 updatedAt == 0L）的陈旧响应覆盖新状态或误删新缓存
            if (isStaleOrAdvance(dto.updatedAt)) {
                return@remoteObservedFlow stateCommitLock.withLock { snapshot.get() }
            }
            // loader 遇到非 404 网络/I/O 错误时抛出异常，防止 RemoteCachedFlow 将空路径标为已刷新而永久卡空白
            val domain = buildDomain(dto, throwOnDownloadError = true)
            commitIfFresh(dto, domain)
        }

    private val snapshot = AtomicReference(backgroundFlow.currentOrNull() ?: NodeBackground())

    override val nodeBackground: Flow<NodeBackground> = backgroundFlow

    override fun nodeBackgroundSnapshot(): NodeBackground = snapshot.get()

    override suspend fun updateNodeBackground(
        mode: String?,
        solidColor: String?,
        gradientId: String?,
        imageOpacity: Float?,
        showOnLockScreen: Boolean?,
    ) {
        val dto: NodeBackgroundDto = client.put(
            "/node-background",
            NodeBackgroundPatchDto(
                mode = mode,
                solidColor = solidColor,
                gradientId = gradientId,
                imageOpacity = imageOpacity,
                showOnLockScreen = showOnLockScreen,
            ),
        )
        if (isStaleOrAdvance(dto.updatedAt)) return
        val domain = buildDomain(dto, throwOnDownloadError = false)
        commitIfFresh(dto, domain)
    }

    override suspend fun uploadNodeBackgroundImage(slot: NodeBackgroundSlot, localFilePath: String) {
        val sourceFile = withContext(Dispatchers.IO) {
            val file = File(localFilePath)
            if (!file.isFile) {
                throw IllegalArgumentException("所选壁纸文件不存在或已被移除")
            }
            val length = file.length()
            if (length <= 0L) {
                throw IllegalArgumentException("所选壁纸文件为空")
            }
            if (length > MAX_BG_BYTES) {
                throw IllegalArgumentException("云端壁纸不能超过 16 MiB")
            }
            file
        }
        // 流式直传（16 KiB 分块），避免 16 MiB 壁纸在 Android 堆上产生 32 MiB 连续 ByteArray 峰值 OOM
        val dto: NodeBackgroundDto = withContext(Dispatchers.IO) {
            sourceFile.inputStream().use { input ->
                client.postStreamForJson("/node-background/image/${slot.wire}", input)
            }
        }
        if (isStaleOrAdvance(dto.updatedAt)) return
        // 按槽位互斥流式落盘并在挂起前后双检高水位，杜绝迟到响应回写或误删更新版本的壁纸文件
        val newVer = if (slot == NodeBackgroundSlot.LANDSCAPE) dto.landscapeVersion else dto.portraitVersion
        if (newVer.isNotBlank()) {
            mutexFor(slot).withLock {
                if (isStale(dto.updatedAt)) return@withLock
                val written = copySlotCacheStreaming(slot, newVer, sourceFile)
                if (isStale(dto.updatedAt)) {
                    withContext(Dispatchers.IO) {
                        if (written.absolutePath != slotRefFor(slot).get().path) {
                            written.delete()
                        }
                    }
                    return@withLock
                }
                slotRefFor(slot).set(CachedSlot(version = newVer, path = written.absolutePath))
                pruneSlotCache(slot, keepName = written.name)
            }
        }
        if (isStale(dto.updatedAt)) return
        val domain = buildDomain(dto, throwOnDownloadError = false)
        commitIfFresh(dto, domain)
    }

    override suspend fun deleteNodeBackgroundImage(slot: NodeBackgroundSlot) {
        val dto: NodeBackgroundDto = client.delete("/node-background/image/${slot.wire}")
        if (isStaleOrAdvance(dto.updatedAt)) return
        val domain = buildDomain(dto, throwOnDownloadError = false)
        commitIfFresh(dto, domain)
    }

    private fun mutexFor(slot: NodeBackgroundSlot): Mutex =
        if (slot == NodeBackgroundSlot.LANDSCAPE) landscapeMutex else portraitMutex

    private fun slotRefFor(slot: NodeBackgroundSlot): AtomicReference<CachedSlot> =
        if (slot == NodeBackgroundSlot.LANDSCAPE) cachedLandscape else cachedPortrait

    private fun isStale(updatedAt: Long): Boolean = updatedAt < highestSeenUpdatedAt.get()

    /** 返回 true 表示候选版本已过时（严格小于已见最大 updatedAt，含初始 0L）；否则原子推进高水位并返回 false。 */
    private fun isStaleOrAdvance(candidate: Long): Boolean {
        while (true) {
            val prev = highestSeenUpdatedAt.get()
            if (candidate < prev) return true
            if (candidate == prev) return false
            if (highestSeenUpdatedAt.compareAndSet(prev, candidate)) return false
        }
    }

    private suspend fun commitIfFresh(
        dto: NodeBackgroundDto,
        domain: NodeBackground,
    ): NodeBackground = stateCommitLock.withLock {
        if (isStale(dto.updatedAt)) {
            return@withLock snapshot.get()
        }
        snapshot.set(domain)
        backgroundFlow.updateLocal(domain)
        domain
    }

    private suspend fun buildDomain(
        dto: NodeBackgroundDto,
        throwOnDownloadError: Boolean,
    ): NodeBackground {
        val landscapePath = syncSlotFile(
            slot = NodeBackgroundSlot.LANDSCAPE,
            hasImage = dto.hasLandscape,
            version = dto.landscapeVersion,
            dtoUpdatedAt = dto.updatedAt,
            throwOnDownloadError = throwOnDownloadError,
        )
        val portraitPath = syncSlotFile(
            slot = NodeBackgroundSlot.PORTRAIT,
            hasImage = dto.hasPortrait,
            version = dto.portraitVersion,
            dtoUpdatedAt = dto.updatedAt,
            throwOnDownloadError = throwOnDownloadError,
        )
        return NodeBackground(
            mode = dto.mode,
            solidColor = dto.solidColor,
            gradientId = dto.gradientId,
            imageOpacity = dto.imageOpacity.coerceIn(0f, 1f),
            showOnLockScreen = dto.showOnLockScreen,
            hasLandscape = dto.hasLandscape,
            landscapePath = landscapePath,
            landscapeVersion = dto.landscapeVersion,
            hasPortrait = dto.hasPortrait,
            portraitPath = portraitPath,
            portraitVersion = dto.portraitVersion,
            updatedAt = dto.updatedAt,
        )
    }

    private suspend fun syncSlotFile(
        slot: NodeBackgroundSlot,
        hasImage: Boolean,
        version: String,
        dtoUpdatedAt: Long,
        throwOnDownloadError: Boolean,
    ): String = mutexFor(slot).withLock {
        val ref = slotRefFor(slot)
        val cached = ref.get()
        // 若持锁期间已有更新的 dto 落地（含初始 updatedAt == 0L 晚于新写入返回），直接保留当前槽位路径绝不裁剪新图
        if (isStale(dtoUpdatedAt)) {
            return@withLock cached.path
        }
        if (!hasImage || version.isBlank()) {
            ref.set(CachedSlot())
            pruneSlotCache(slot, keepName = null)
            return@withLock ""
        }
        val target = slotCacheFile(slot, version)
        // 所有磁盘 stat / 长度检查统一在 Dispatchers.IO 上执行，杜绝主线程 StrictMode DiskReadViolation
        val diskHit = withContext(Dispatchers.IO) {
            if (cached.version == version && cached.path == target.absolutePath && target.isFile && target.length() > 0L) {
                return@withContext target.absolutePath
            }
            if (target.isFile && target.length() > 0L) target.absolutePath else null
        }
        if (isStale(dtoUpdatedAt)) {
            return@withLock ref.get().path
        }
        if (diskHit != null) {
            ref.set(CachedSlot(version = version, path = diskHit))
            return@withLock diskHit
        }
        // 流式直落盘（走 streamClient），避免 16 MiB 壁纸在堆上整块分配 ByteArray
        val dlResult = runSuspendCatching {
            client.downloadToFile("/node-background/image/${slot.wire}?fallback=false", target)
        }
        // 下载挂起恢复后立即复检高水位：若期间更新版本已落地，清理无主旧文件且绝不覆盖/裁剪新缓存
        if (isStale(dtoUpdatedAt)) {
            withContext(Dispatchers.IO) {
                if (target.absolutePath != ref.get().path) {
                    target.delete()
                }
            }
            return@withLock ref.get().path
        }
        val downloaded = dlResult.getOrElse { err ->
            MineLog.w(TAG, "下载云端壁纸失败 slot=${slot.wire} ver=$version", err)
            if (throwOnDownloadError) throw err
            return@withLock withContext(Dispatchers.IO) {
                cached.path.takeIf { it.isNotBlank() && File(it).isFile }.orEmpty()
            }
        }
        when (downloaded) {
            is RemoteFileDownloadResult.NotFound -> {
                ref.set(CachedSlot())
                pruneSlotCache(slot, keepName = null)
                ""
            }
            is RemoteFileDownloadResult.NotModified,
            is RemoteFileDownloadResult.Downloaded -> {
                pruneSlotCache(slot, keepName = target.name)
                ref.set(CachedSlot(version = version, path = target.absolutePath))
                target.absolutePath
            }
        }
    }

    private fun slotCacheFile(slot: NodeBackgroundSlot, version: String): File {
        val safeVer = version.replace(SAFE_CHARS, "_")
        return File(cacheDir, "${slot.wire}_$safeVer.img")
    }

    private suspend fun copySlotCacheStreaming(slot: NodeBackgroundSlot, version: String, sourceFile: File): File =
        withContext(Dispatchers.IO) {
            cacheDir.mkdirs()
            val target = slotCacheFile(slot, version)
            val tmp = File(cacheDir, "${target.name}.${System.nanoTime()}.tmp")
            try {
                sourceFile.inputStream().use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(16 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            copied += read
                            if (copied > MAX_BG_BYTES) {
                                throw IllegalArgumentException("云端壁纸不能超过 16 MiB")
                            }
                            output.write(buf, 0, read)
                        }
                    }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
            target
        }

    private suspend fun pruneSlotCache(slot: NodeBackgroundSlot, keepName: String?) = withContext(Dispatchers.IO) {
        pruneSlotCacheSync(slot, keepName)
    }

    private fun pruneSlotCacheSync(slot: NodeBackgroundSlot, keepName: String?) {
        val prefix = "${slot.wire}_"
        cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".img") && file.name != keepName) {
                file.delete()
            }
        }
    }

    private companion object {
        const val TAG = "RemoteNodeBgRepo"
        const val MAX_BG_BYTES = 16 * 1024 * 1024
        val SAFE_CHARS = Regex("[^a-zA-Z0-9._-]")
    }
}
