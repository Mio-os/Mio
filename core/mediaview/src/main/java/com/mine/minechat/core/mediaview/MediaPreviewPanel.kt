package com.mine.minechat.core.mediaview

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaImageTime
import com.mine.minechat.core.domain.repository.MediaLink

private val PreviewPanelCorner = 20.dp
private val PreviewPanelBlur = 20.dp
private val PreviewDetailsHeight = 208.dp

@Composable
internal fun MediaPreviewPanel(
    image: MediaImageState,
    link: MediaLink?,
    valid: Boolean,
    isolated: Boolean,
    expanded: Boolean,
    title: String?,
    titleModifier: Modifier,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(PreviewPanelCorner)
    Box(modifier.clip(shape)) {
        val blur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && image.source != null
        if (blur) {
            MediaImageThumbnail(
                source = image.source,
                description = null,
                modifier = Modifier.matchParentSize().blur(PreviewPanelBlur, BlurredEdgeTreatment(shape)),
                isolated = isolated,
                scale = ContentScale.Crop,
            )
        }
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = if (blur) 0.72f else 0.84f)))
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.padding(Dimens.spacingM)) {
                val info = image.info
                Text(title ?: stringResource(R.string.media_image), modifier = titleModifier,
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                info?.description?.let { description ->
                    Text(description, style = MaterialTheme.typography.bodySmall,
                        maxLines = if (expanded) 4 else 1, overflow = TextOverflow.Ellipsis)
                }
                Text(imageUrlStatus(info, link, valid), style = MaterialTheme.typography.bodySmall)
                AnimatedVisibility(expanded) { PreviewDetails(info, link) }
                actions()
            }
        }
    }
}

@Composable
internal fun imageUrlStatus(info: MediaImageInfo?, link: MediaLink?, valid: Boolean): String = stringResource(
    when {
        link != null && !valid -> R.string.media_url_expired
        link != null -> R.string.media_url_available
        info?.sourceUrl != null -> R.string.media_url_expiry_unknown
        info?.hasCloudObject == true -> R.string.media_cloud_present
        else -> R.string.media_url_missing
    },
)

@Composable
private fun PreviewDetails(info: MediaImageInfo?, link: MediaLink?) {
    val unknown = stringResource(R.string.media_unknown)
    SelectionContainer {
        Column(Modifier.heightIn(max = PreviewDetailsHeight).verticalScroll(rememberScrollState())) {
            info?.originalFileName?.let { Text(stringResource(R.string.media_original_filename, it)) }
            Text(stringResource(R.string.media_hash, info?.sha256 ?: unknown))
            val time = info?.time
            val timeKind = info?.timeKind
            if (time != null && timeKind != null) {
                val label = when (timeKind) {
                    MediaImageTime.Created -> R.string.media_created
                    MediaImageTime.Message -> R.string.media_message_time
                    MediaImageTime.Modified -> R.string.media_modified
                }
                Text(stringResource(label, formatImageTime(time)))
            } else {
                Text(stringResource(R.string.media_created, unknown))
            }
            val width = info?.width
            val height = info?.height
            if (width != null && height != null) Text(stringResource(R.string.media_resolution, width, height))
            info?.mime?.let { Text(it) }
            info?.sizeBytes?.let { Text(android.text.format.Formatter.formatShortFileSize(
                androidx.compose.ui.platform.LocalContext.current, it,
            )) }
            Text(stringResource(if (info?.localFile == null) R.string.media_local_absent else R.string.media_local_present))
            link?.expiresAt?.let { Text(stringResource(R.string.media_expiration, formatImageTime(it.toEpochMilli()))) }
            (link?.url ?: info?.sourceUrl)?.let { url ->
                Text(stringResource(R.string.media_display_url, url), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
