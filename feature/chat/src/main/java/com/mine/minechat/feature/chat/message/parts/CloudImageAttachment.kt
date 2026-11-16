package com.mine.minechat.feature.chat.message.parts

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.richtext.ImagePreviewDialog
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

private const val CloudImageWidthFraction = 0.72f
private val CloudImageCorner = 16.dp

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
    var previewVisible by remember(reference) { mutableStateOf(false) }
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
    val model = remember(local, url) {
        ImageRequest.Builder(context).data(local ?: url).diskCachePolicy(CachePolicy.DISABLED).build()
    }
    val previewSource = local?.let { Uri.fromFile(it).toString() } ?: url
    CloudImageThumbnail(
        model, loader, modifier, previewSource != null, failure,
        onPreview = { previewVisible = true },
        onRetry = { attempt++ },
        onError = {
            if (local == null && attempt == 0) attempt++ else failure = true
        },
    )
    if (previewVisible && previewSource != null) {
        ImagePreviewDialog(
            src = previewSource,
            onDismiss = { previewVisible = false },
            model = model,
            imageLoader = loader,
            showGalleryDownload = false,
        ) {
            CloudImageSaveAction(local != null, saving) {
                saving = true
                scope.launch {
                    try {
                        local = media.saveLocal(reference)
                        failure = false
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        Toast.makeText(context, R.string.chat_image_download_failed, Toast.LENGTH_SHORT).show()
                    } finally {
                        saving = false
                    }
                }
            }
            ImageBase64Export(reference.substringAfterLast('/')) { media.exportBase64(reference, it) }
        }
    }
}

@Composable
private fun CloudImageThumbnail(
    model: ImageRequest,
    loader: ImageLoader,
    modifier: Modifier,
    hasPreview: Boolean,
    failure: Boolean,
    onPreview: () -> Unit,
    onRetry: () -> Unit,
    onError: () -> Unit,
) {
    Column(modifier) {
        AsyncImage(
            model = model,
            contentDescription = stringResource(R.string.chat_attachment_preview_image),
            imageLoader = loader,
            modifier = Modifier.fillMaxWidth(CloudImageWidthFraction).aspectRatio(1f)
                .clip(RoundedCornerShape(CloudImageCorner))
                .clickable(enabled = hasPreview, role = Role.Button, onClick = onPreview),
            onError = { if (hasPreview) onError() },
        )
        if (failure) TextButton(onClick = onRetry) { Text(stringResource(R.string.image_cloud_retry)) }
    }
}

@Composable
private fun CloudImageSaveAction(saved: Boolean, saving: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = !saved && !saving,
        colors = ButtonDefaults.textButtonColors(
            contentColor = Color.White, disabledContentColor = Color.White.copy(alpha = 0.65f),
        ),
    ) {
        Text(stringResource(if (saved) R.string.image_cloud_saved else R.string.image_cloud_save_local))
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
