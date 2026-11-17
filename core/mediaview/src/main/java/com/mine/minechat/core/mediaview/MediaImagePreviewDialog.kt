package com.mine.minechat.core.mediaview

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.MediaLink
import com.mine.minechat.core.domain.repository.MediaImageSize
import com.mine.minechat.core.domain.repository.MediaOriginalMissing
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import com.mine.minechat.core.domain.repository.MediaRepository
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun MediaImagePreviewDialog(
    repository: MediaRepository, reference: String, onDismiss: () -> Unit, showActions: Boolean = true,
    initialImageSize: MediaImageSize? = null,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        MediaImagePreviewContent(repository, reference, onDismiss, Modifier.fillMaxSize(),
            showActions = showActions, initialImageSize = initialImageSize)
    }
}

@Composable
fun MediaImagePreviewContent(
    repository: MediaRepository,
    reference: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    localFile: File? = null,
    initialImageSize: MediaImageSize? = null,
    imagePlaceholder: Painter? = null,
    imageModifier: Modifier = Modifier,
    showActions: Boolean = true,
    initialImage: MediaImageState? = null,
    titleModifier: Modifier = Modifier,
    panelModifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var revision by remember(reference) { mutableIntStateOf(0) }
    var expanded by remember(reference) { mutableStateOf(false) }
    var showBase64 by remember(reference) { mutableStateOf(false) }
    var working by remember(reference) { mutableStateOf(false) }
    var problem by remember(reference) { mutableStateOf<Int?>(null) }
    val loaded = rememberMediaImage(repository, reference, revision)
    val image = initialImage?.takeIf {
        it.source != null && loaded.source == null && !loaded.failed && !loaded.deleted
    } ?: loaded
    val link by remember(repository, reference) { repository.imageLink(reference) }.collectAsState(initial = null)
    val settings by repository.settings.collectAsState()
    val valid = rememberLinkValidity(link)
    val isolated = reference.startsWith(MediaReferencePrefix) || image.info?.hasCloudObject == true
    fun perform(action: suspend () -> Unit) {
        if (working) return
        working = true
        problem = null
        scope.launch {
            try {
                action()
                revision++
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: MediaOriginalMissing) {
                problem = R.string.media_original_missing
            } catch (_: Exception) {
                problem = R.string.media_operation_failed
            } finally {
                working = false
            }
        }
    }
    MediaPreviewFrame(onDismiss, modifier, image.failed, image = {
        if (image.deleted) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.media_image_deleted), color = Color.White)
        } else {
            MediaPreviewPicture(localFile ?: image.source, isolated, onDismiss, imageModifier,
                (loaded.info?.size ?: initialImageSize)?.aspectRatio, imagePlaceholder)
        }
    }) {
        if (!showActions || image.deleted) return@MediaPreviewFrame
        MediaPreviewPanel(
            image, link, valid, isolated, expanded,
            title = image.info?.title ?: initialImage?.info?.title,
            titleModifier = titleModifier,
            modifier = Modifier.fillMaxWidth().then(panelModifier),
        ) {
            problem?.let { Text(stringResource(it), color = Color.White) }
            MediaPreviewActions(
                image, link, valid, settings.connected, working, expanded,
                onToggleDetails = { expanded = !expanded },
                onShowBase64 = { showBase64 = true },
                onRefresh = { perform { repository.refreshImageLink(reference) } },
                onKeepLocal = { perform { repository.saveLocal(reference) } },
                onRetry = { revision++ },
            )
            if (problem == R.string.media_original_missing && image.info?.sha256 != null) {
                RestoreMediaOriginal(repository, reference, ::perform)
            }
            MediaPreviewExports(repository, reference, image, onSaved = { problem = null; revision++ },
                onFailure = { problem = R.string.media_operation_failed })
        }
    }
    if (showBase64 && !image.deleted) MediaBase64Page(repository, reference, onDismiss = { showBase64 = false; revision++ })
}

@Composable
private fun MediaPreviewPicture(
    source: Any?,
    isolated: Boolean,
    onDismiss: () -> Unit,
    imageModifier: Modifier,
    aspectRatio: Float?,
    placeholder: Painter?,
) {
    // 用窗口尺寸请求大图，避免共享元素从缩略图开始时只解码小图。
    val decodeSize = if (source is File || aspectRatio != null) {
        LocalWindowInfo.current.containerSize.takeIf { it.width > 0 && it.height > 0 }
    } else null
    ZoomablePreviewImage(
        model = rememberMediaImageRequest(source, isolated, decodeSize),
        onSingleTap = onDismiss,
        modifier = Modifier.fillMaxSize(),
        imageLoader = mediaImageLoader(isolated),
        imageModifier = imageModifier,
        aspectRatio = aspectRatio,
        placeholder = placeholder,
    )
}

@Composable
private fun RestoreMediaOriginal(
    repository: MediaRepository, reference: String, run: (suspend () -> Unit) -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run {
            repository.restoreOriginal(reference, ImageBytes { output ->
                requireNotNull(resolver.openInputStream(uri)).use { it.copyTo(output) }
            })
        }
    }
    PreviewAction(R.string.media_import_original, { launcher.launch(arrayOf("image/*")) })
}

@Composable
private fun MediaPreviewFrame(
    onDismiss: () -> Unit,
    modifier: Modifier,
    failed: Boolean,
    image: @Composable () -> Unit,
    panel: @Composable () -> Unit,
) {
    Box(modifier.background(Color.Black)) {
        if (failed) {
            Text(stringResource(R.string.media_image_unavailable), color = Color.White,
                modifier = Modifier.align(Alignment.Center))
        } else {
            image()
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(Dimens.spacingS),
        ) {
            Icon(AppIcons.Close, stringResource(R.string.media_close), Modifier.size(Dimens.iconMedium),
                tint = Color.White)
        }
        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(Dimens.spacingM)) { panel() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaPreviewActions(
    image: MediaImageState, link: MediaLink?, valid: Boolean, connected: Boolean, working: Boolean,
    expanded: Boolean, onToggleDetails: () -> Unit, onShowBase64: () -> Unit, onRefresh: () -> Unit,
    onKeepLocal: () -> Unit, onRetry: () -> Unit,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val info = image.info
    val url = link?.takeIf { valid }?.url ?: info?.sourceUrl
    FlowRow {
        PreviewAction(if (expanded) R.string.media_details_hide else R.string.media_details, onToggleDetails)
        PreviewAction(R.string.media_view_base64, onShowBase64, image.source != null)
        if (url != null) {
            PreviewAction(R.string.media_copy_url, {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("URL", url))) }
            })
        }
        if (info?.hasCloudObject == true || connected && info?.localFile != null) {
            PreviewAction(if (info.hasCloudObject) R.string.media_refresh_url else R.string.media_create_url,
                onRefresh, !working)
        }
        if (info?.hasCloudObject == true && info.localFile == null && !image.failed) {
            PreviewAction(R.string.media_save_local, onKeepLocal, !working)
        }
        if (image.failed) PreviewAction(R.string.media_retry, onRetry, !working)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaPreviewExports(
    repository: MediaRepository, reference: String, image: MediaImageState, onSaved: () -> Unit, onFailure: () -> Unit,
) {
    if (image.source == null) return
    FlowRow {
        MediaFileButton(R.string.media_download, image.info?.mime ?: "application/octet-stream", prepare = {
            val file = repository.saveLocal(reference)
            MediaExport(file.name) { output -> file.inputStream().use { it.copyTo(output) } }
        }, onSaved, onFailure)
        MediaFileButton(R.string.media_export_base64, "text/plain", prepare = {
            val file = repository.saveLocal(reference)
            MediaExport("${file.nameWithoutExtension}.b64") { repository.exportBase64(reference, it) }
        }, onSaved, onFailure)
    }
}

@Composable
private fun PreviewAction(label: Int, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(enabled = enabled, onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
        Text(stringResource(label))
    }
}

@Composable
fun rememberLinkValidity(link: MediaLink?): Boolean {
    val valid by produceState(link != null && link.isCurrent(), link) {
        value = link != null && link.isCurrent()
        val expiration = link?.expiresAt ?: return@produceState
        val remaining = expiration.toEpochMilli() - Instant.now().toEpochMilli()
        if (remaining > 0) delay(remaining)
        value = false
    }
    return valid
}
