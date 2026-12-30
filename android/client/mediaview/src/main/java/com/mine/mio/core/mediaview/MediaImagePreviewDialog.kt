package com.mine.mio.core.mediaview

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.AppSnackbarHost
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.LocalAppSnackbarState
import com.mine.mio.core.designsystem.component.MioDialog
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.mediaScrimSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaOriginalMissing
import com.mine.mio.core.domain.repository.MediaReferencePrefix
import com.mine.mio.core.domain.repository.MediaRepository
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
    MioDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogSnackbar = remember { AppSnackbarState() }
        CompositionLocalProvider(LocalAppSnackbarState provides dialogSnackbar) {
            Box(Modifier.fillMaxSize()) {
                MediaImagePreviewContent(
                    repository, reference, onDismiss, Modifier.fillMaxSize(),
                    showActions = showActions, initialImageSize = initialImageSize,
                )
                AppSnackbarHost(
                    state = dialogSnackbar,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding(),
                    placement = AppSnackbarPlacement.Bottom,
                )
            }
        }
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
    var working by remember(reference) { mutableStateOf(false) }
    var problem by remember(reference) { mutableStateOf<Int?>(null) }
    val isLocalDraft = remember(reference, localFile) {
        !reference.startsWith(LibraryImageReferencePrefix) && localFile?.isFile == true
    }
    val loaded = if (isLocalDraft) MediaImageState(source = localFile) else rememberMediaImage(repository, reference, revision)
    val image = initialImage?.takeIf {
        it.source != null && loaded.source == null && !loaded.failed && !loaded.deleted
    } ?: loaded
    val flowLink by remember(repository, reference, isLocalDraft) {
        if (isLocalDraft) kotlinx.coroutines.flow.flowOf(null) else repository.imageLink(reference)
    }.collectAsState(initial = null)
    var refreshedLink by remember(reference) { mutableStateOf<MediaLink?>(null) }
    LaunchedEffect(flowLink, refreshedLink) {
        if (refreshedLink != null && flowLink == refreshedLink) refreshedLink = null
    }
    val link = refreshedLink ?: flowLink
    val settings by repository.settings.collectAsState()
    val valid = rememberLinkValidity(link)
    val previewSource = localFile ?: image.source
    // 本地文件不走网络隔离 ImageLoader，避免生成云端链接后 hasCloudObject 变 true 导致整图与模糊底栏重解码闪烁。
    val isolated = previewSource !is File && (reference.startsWith(MediaReferencePrefix) || image.info?.hasCloudObject == true)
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
                expanded = true
            } catch (_: Exception) {
                problem = R.string.media_operation_failed
            } finally {
                working = false
            }
        }
    }
    MediaPreviewFrame(onDismiss, modifier, image.failed, image = {
        if (image.deleted) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.media_image_deleted), color = MaterialTheme.extendColors.onScrim)
        } else {
            MediaPreviewPicture(previewSource, isolated, onDismiss, imageModifier,
                (loaded.info?.size ?: initialImageSize)?.aspectRatio, imagePlaceholder)
        }
    }) {
        if (!showActions || image.deleted) return@MediaPreviewFrame
        MediaPreviewPanel(
            image, link, isolated, expanded,
            title = image.info?.title ?: initialImage?.info?.title,
            titleModifier = titleModifier,
            modifier = Modifier.fillMaxWidth().then(panelModifier),
            problem = problem,
            url = {
                MediaPreviewUrlRow(image.info, link, valid, settings.connected, working) {
                    perform { refreshedLink = repository.refreshImageLink(reference) }
                }
            },
            actions = {
                MediaPreviewPrimaryActions(
                    repository, reference, image, expanded,
                    onToggleDetails = { expanded = !expanded },
                    onSaved = { problem = null; revision++ },
                    onFailure = { problem = R.string.media_operation_failed },
                )
            },
        ) {
            if (image.info?.hasCloudObject == true && image.info.localFile == null && !image.failed) {
                MediaPreviewAction(R.string.media_save_local, { perform { repository.saveLocal(reference) } }, !working)
            }
            if (image.failed) {
                MediaPreviewAction(R.string.media_retry, { revision++ }, !working)
            }
            if (problem == R.string.media_original_missing && image.info?.sha256 != null) {
                RestoreMediaOriginal(repository, reference, ::perform)
            }
        }
    }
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
            val bytes = requireNotNull(resolver.openInputStream(uri)).use { stream ->
                com.mine.mio.core.model.readStreamBounded(stream, 20 * 1024 * 1024, "原图体积超过 20 MB 上限")
            }
            repository.restoreOriginal(reference, ImageBytes { output -> output.write(bytes) })
        }
    }
    MediaPreviewAction(R.string.media_import_original, { launcher.launch(arrayOf("image/*")) })
}

@Composable
private fun MediaPreviewFrame(
    onDismiss: () -> Unit,
    modifier: Modifier,
    failed: Boolean,
    image: @Composable () -> Unit,
    panel: @Composable () -> Unit,
) {
    val scrim = MaterialTheme.styleColors.colorScheme.scrim
    val onScrim = MaterialTheme.extendColors.onScrim
    Box(modifier.surface(mediaScrimSurface(scrim), RectangleShape)) {
        if (failed) {
            Text(stringResource(R.string.media_image_unavailable), color = onScrim,
                modifier = Modifier.align(Alignment.Center))
        } else {
            image()
        }
        MioIconButton(
            onClick = onDismiss,
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(Dimens.spacingS),
        ) {
            Icon(LocalMioIconPack.current.resolve(MioIconKey.Close), stringResource(R.string.media_close), Modifier.size(Dimens.iconMedium),
                tint = onScrim)
        }
        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(Dimens.spacingM)) { panel() }
    }
}

@Composable
fun rememberLinkValidity(link: MediaLink?): Boolean {
    var expired by remember(link) { mutableStateOf(false) }
    LaunchedEffect(link) {
        val expiration = link?.expiresAt ?: return@LaunchedEffect
        val remaining = expiration.toEpochMilli() - Instant.now().toEpochMilli()
        if (remaining > 0) delay(remaining)
        expired = true
    }
    return link != null && !expired && link.isCurrent()
}
