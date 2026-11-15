package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.feature.chat.R
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
internal fun CloudImageAttachment(reference: String, modifier: Modifier, media: MediaRepository = koinInject()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loader = remember(context) { cloudImageLoader(context) }
    var local by remember(reference) { mutableStateOf<File?>(null) }
    var url by remember(reference) { mutableStateOf<String?>(null) }
    var failure by remember(reference) { mutableStateOf(false) }
    var saving by remember(reference) { mutableStateOf(false) }
    var attempt by remember(reference) { mutableStateOf(0) }
    LaunchedEffect(reference, attempt) {
        try {
            local = media.localCopy(reference)
            if (local == null) url = media.previewUrl(reference)
            failure = false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failure = true
        }
    }
    Column(modifier) {
        val model = remember(local, url) {
            ImageRequest.Builder(context).data(local ?: url)
                .diskCachePolicy(CachePolicy.DISABLED).build()
        }
        AsyncImage(model = model, contentDescription = null, imageLoader = loader,
            modifier = Modifier.fillMaxWidth(0.72f).aspectRatio(1f), onError = {
            if (local == null && attempt == 0) attempt++ else failure = true
        })
        if (failure) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.image_cloud_retry)) }
        if (local == null) TextButton(enabled = !saving, onClick = {
            saving = true
            scope.launch {
                try {
                    local = media.saveLocal(reference)
                    failure = false
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failure = true
                } finally {
                    saving = false
                }
            }
        }) { Text(stringResource(R.string.image_cloud_save_local)) }
        if (local != null) Text(stringResource(R.string.image_cloud_saved))
        ImageBase64Export(reference.substringAfterLast('/')) { media.exportBase64(reference, it) }
    }
}

@Volatile
private var isolatedCloudLoader: ImageLoader? = null

private fun cloudImageLoader(context: android.content.Context): ImageLoader =
    isolatedCloudLoader ?: synchronized(CloudImageLoaderLock) {
        isolatedCloudLoader ?: ImageLoader.Builder(context.applicationContext)
            .components {
                val client: okhttp3.Call.Factory = okhttp3.OkHttpClient.Builder().followRedirects(false).build()
                add(OkHttpNetworkFetcherFactory(client))
            }
            .build().also { isolatedCloudLoader = it }
    }

private val CloudImageLoaderLock = Any()
