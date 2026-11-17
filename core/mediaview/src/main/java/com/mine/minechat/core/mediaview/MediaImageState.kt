package com.mine.minechat.core.mediaview

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import com.mine.minechat.core.domain.repository.MediaRepository
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient

data class MediaImageState(val info: MediaImageInfo? = null, val source: Any? = null, val failed: Boolean = false)

@Composable
fun rememberMediaImage(repository: MediaRepository, reference: String, revision: Int = 0) =
    produceState(MediaImageState(), repository, reference, revision) {
        try {
            val info = repository.imageInfo(reference)
            value = value.copy(info = info)
            val remote = reference.startsWith(MediaReferencePrefix) && info.localFile == null
            val source = info.localFile ?: if (remote) repository.previewUrl(reference) else reference
            value = MediaImageState(if (remote) repository.imageInfo(reference) else info, source)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            value = value.copy(failed = true, source = null)
        }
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
