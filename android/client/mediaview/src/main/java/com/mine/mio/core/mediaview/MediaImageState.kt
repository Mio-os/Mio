package com.mine.mio.core.mediaview

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.NodeStorageLayout
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaImageDeleted
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.log.MineLog
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/**
 * 当前媒体展示作用域对应的节点 ID（null 时自动回退至 [MediaImageNodeCaches.activeNodeId]）。
 * 用于防止切换本机/远端节点后 `rememberMediaImage` 或 Coil 内存缓存跨节点复用同引用旧图。
 */
val LocalMediaNodeScope: ProvidableCompositionLocal<String?> = compositionLocalOf { null }

/**
 * `client:mediaview` 进程内节点缓存清理与活跃节点追踪入口：
 * 节点热切换时由宿主调用 [onNodeSwitched] 同步活跃节点并清空独立云图 `cloudLoader` 内存缓存。
 */
object MediaImageNodeCaches {
    private val activeNodeFlow = MutableStateFlow(LOCAL_SERVER_NODE_ID)

    val activeNodeId: StateFlow<String> = activeNodeFlow.asStateFlow()

    fun onNodeSwitched(nextNodeId: String) {
        val normalized = NodeStorageLayout.normalizeNodeId(nextNodeId)
        if (activeNodeFlow.value != normalized) {
            activeNodeFlow.value = normalized
            clearCloudMemoryCache()
        }
    }

    fun clearCloudMemoryCache() {
        synchronized(cloudLoaderLock) {
            cloudLoader?.memoryCache?.clear()
        }
    }
}

@Composable
internal fun resolveMediaNodeScope(explicit: String?): String {
    val fromExplicit = explicit?.takeIf { it.isNotBlank() }
    if (fromExplicit != null) return NodeStorageLayout.normalizeNodeId(fromExplicit)
    val fromLocal = LocalMediaNodeScope.current?.takeIf { it.isNotBlank() }
    if (fromLocal != null) return NodeStorageLayout.normalizeNodeId(fromLocal)
    val active by MediaImageNodeCaches.activeNodeId.collectAsState()
    return active
}

data class MediaImageState(
    val info: MediaImageInfo? = null,
    val source: Any? = null,
    val failed: Boolean = false,
    val deleted: Boolean = false,
)

@Composable
fun rememberMediaImageDeleted(
    repository: MediaRepository,
    reference: String,
    nodeScope: String? = null,
): Boolean {
    val resolvedScope = resolveMediaNodeScope(nodeScope)
    val deleted by remember(repository, reference, resolvedScope) {
        repository.observeImageDeleted(reference)
    }.collectAsState(false)
    return deleted
}

@Composable
fun rememberMediaImage(
    repository: MediaRepository,
    reference: String,
    revision: Int = 0,
    nodeScope: String? = null,
): MediaImageState {
    val resolvedScope = resolveMediaNodeScope(nodeScope)
    val removed = rememberMediaImageDeleted(repository, reference, resolvedScope)
    // 状态按 (repository, reference, resolvedScope) 持有：切节点时立即重置避免跨节点复用旧图；
    // 同节点内 revision 刷新期间保留已有 source，真正避免整图与底栏模糊背景闪断一帧。
    var state by remember(repository, reference, resolvedScope) { mutableStateOf(MediaImageState()) }
    LaunchedEffect(repository, reference, revision, removed, resolvedScope) {
        if (removed) return@LaunchedEffect
        try {
            val info = repository.imageInfo(reference)
            if (info.deleted) {
                state = MediaImageState(info = info, deleted = true)
                return@LaunchedEffect
            }
            state = state.copy(info = info, failed = false, deleted = false)
            val remote = info.localFile == null && (info.hasCloudObject || info.sourceUrl != null)
            if (remote && info.size == null) {
                // First use of a cloud-only image records the original dimensions, independent of thumbnail sampling.
                val local = try {
                    repository.saveLocal(reference)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (deleted: MediaImageDeleted) {
                    throw deleted
                } catch (e: Exception) {
                    MineLog.w("MediaImageState", "预拉取云端原图以探测尺寸失败（ref=$reference）：${e.message}")
                    null
                }
                if (local != null) {
                    state = MediaImageState(repository.imageInfo(reference), local)
                    return@LaunchedEffect
                }
            }
            val source = info.localFile ?: repository.previewUrl(reference)
            state = MediaImageState(if (remote && info.hasCloudObject) repository.imageInfo(reference) else info, source)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: MediaImageDeleted) {
            state = MediaImageState(deleted = true)
        } catch (e: Exception) {
            MineLog.w("MediaImageState", "加载媒体图片失败（node=$resolvedScope ref=$reference）：${e.message}")
            state = state.copy(failed = true, source = null)
        }
    }
    return if (removed) MediaImageState(deleted = true) else state
}

internal fun mediaScopedCacheKey(nodeScope: String, source: Any?, decodeSize: IntSize? = null): String? {
    val raw = when (source) {
        is String -> source.takeIf { it.isNotBlank() }
        is File -> "${source.absolutePath}@${source.lastModified()}:${source.length()}"
        else -> null
    } ?: return null
    val normalizedNode = NodeStorageLayout.normalizeNodeId(nodeScope)
    val sizeTag = decodeSize?.let { "#${it.width}x${it.height}" }.orEmpty()
    return "node:$normalizedNode|$raw$sizeTag"
}

@Composable
internal fun rememberMediaImageRequest(
    source: Any?,
    isolated: Boolean,
    decodeSize: IntSize? = null,
    nodeScope: String? = null,
): ImageRequest {
    val context = LocalContext.current
    val resolvedScope = resolveMediaNodeScope(nodeScope)
    return remember(context, source, isolated, decodeSize, resolvedScope) {
        ImageRequest.Builder(context).data(source).apply {
            mediaScopedCacheKey(resolvedScope, source, decodeSize)?.let { memoryCacheKey(it) }
            if (isolated) {
                diskCachePolicy(CachePolicy.DISABLED)
            } else {
                mediaScopedCacheKey(resolvedScope, source, decodeSize = null)?.let { diskCacheKey(it) }
            }
            if (decodeSize != null) size(decodeSize.width, decodeSize.height)
        }.build()
    }
}

@Composable
internal fun mediaImageLoader(isolated: Boolean, nodeScope: String? = null): ImageLoader {
    val context = LocalContext.current
    val resolvedScope = resolveMediaNodeScope(nodeScope)
    return if (isolated) {
        remember(context, resolvedScope) { isolatedLoader(context, resolvedScope) }
    } else {
        SingletonImageLoader.get(context)
    }
}

@Volatile
private var cloudLoader: ImageLoader? = null
@Volatile
private var cloudLoaderNodeScope: String = LOCAL_SERVER_NODE_ID
private val cloudLoaderLock = Any()

private fun isolatedLoader(context: Context, nodeScope: String): ImageLoader {
    val normalized = NodeStorageLayout.normalizeNodeId(nodeScope)
    val existing = cloudLoader
    if (existing != null && cloudLoaderNodeScope == normalized) return existing
    return synchronized(cloudLoaderLock) {
        val loader = cloudLoader ?: ImageLoader.Builder(context.applicationContext).components {
            val client: okhttp3.Call.Factory = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
            add(OkHttpNetworkFetcherFactory(client))
        }.build().also { cloudLoader = it }
        if (cloudLoaderNodeScope != normalized) {
            loader.memoryCache?.clear()
            cloudLoaderNodeScope = normalized
        }
        loader
    }
}

fun formatImageTime(timestamp: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    .format(Date(timestamp))
