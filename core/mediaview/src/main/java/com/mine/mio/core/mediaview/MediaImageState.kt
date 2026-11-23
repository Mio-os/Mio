package com.mine.mio.core.mediaview

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaImageDeleted

import com.mine.mio.core.domain.repository.MediaRepository
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient

data class MediaImageState(
    val info: MediaImageInfo? = null,
    val source: Any? = null,
    val failed: Boolean = false,
    val deleted: Boolean = false,
)

@Composable
fun rememberMediaImageDeleted(repository: MediaRepository, reference: String): Boolean {
    val deleted by remember(repository, reference) { repository.observeImageDeleted(reference) }.collectAsState(false)
    return deleted
}

@Composable
fun rememberMediaImage(repository: MediaRepository, reference: String, revision: Int = 0): MediaImageState {
    val removed = rememberMediaImageDeleted(repository, reference)
    val state by produceState(MediaImageState(), repository, reference, revision, removed) {
        if (removed) return@produceState
        try {
            val info = repository.imageInfo(reference)
            if (info.deleted) {
                value = MediaImageState(info = info, deleted = true)
                return@produceState
            }
            // 刷新元数据期间保留已有 source，避免整图与底栏模糊背景闪断一帧。
            value = value.copy(info = info, failed = false, deleted = false)
            val remote = info.localFile == null && (info.hasCloudObject || info.sourceUrl != null)
            if (remote && info.size == null) {
                // First use of a cloud-only image records the original dimensions, independent of thumbnail sampling.
                val local = try {
                    repository.saveLocal(reference)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (deleted: MediaImageDeleted) {
                    throw deleted
                } catch (_: Exception) {
                    null
                }
                if (local != null) {
                    value = MediaImageState(repository.imageInfo(reference), local)
                    return@produceState
                }
            }
            val source = info.localFile ?: repository.previewUrl(reference)
            value = MediaImageState(if (remote && info.hasCloudObject) repository.imageInfo(reference) else info, source)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: MediaImageDeleted) {
            value = MediaImageState(deleted = true)
        } catch (_: Exception) {
            value = value.copy(failed = true, source = null)
        }
    }
    return if (removed) MediaImageState(deleted = true) else state
}

@Composable
internal fun rememberMediaImageRequest(source: Any?, isolated: Boolean, decodeSize: IntSize? = null): ImageRequest {
    val context = LocalContext.current
    return remember(context, source, isolated, decodeSize) {
        ImageRequest.Builder(context).data(source).apply {
            if (isolated) diskCachePolicy(CachePolicy.DISABLED)
            if (decodeSize != null) size(decodeSize.width, decodeSize.height)
        }.build()
    }
}

@Composable
internal fun mediaImageLoader(isolated: Boolean): ImageLoader {
    val context = LocalContext.current
    return if (isolated) remember(context) { isolatedLoader(context) } else SingletonImageLoader.get(context)
}

@Volatile
private var cloudLoader: ImageLoader? = null
private val cloudLoaderLock = Any()

private fun isolatedLoader(context: Context): ImageLoader = cloudLoader ?: synchronized(cloudLoaderLock) {
    cloudLoader ?: ImageLoader.Builder(context.applicationContext).components {
        val client: okhttp3.Call.Factory = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
        add(OkHttpNetworkFetcherFactory(client))
    }.build().also { cloudLoader = it }
}

fun formatImageTime(timestamp: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    .format(Date(timestamp))
