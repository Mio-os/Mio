package com.mine.mio.core.mediaview

import android.os.Build
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mediaScrimSurface
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.styleBlur
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaImageTime
import com.mine.mio.core.domain.repository.MediaLink

private val PreviewPanelCorner = 20.dp
private val PreviewPanelBlur = 20.dp
private val PreviewDetailsHeight = 208.dp
private const val HashPrefixLength = 8
private const val PreviewDetailsTransitionMillis = 180

@Composable
internal fun MediaPreviewPanel(
    image: MediaImageState,
    link: MediaLink?,
    isolated: Boolean,
    expanded: Boolean,
    title: String?,
    titleModifier: Modifier,
    problem: Int?,
    modifier: Modifier = Modifier,
    url: @Composable () -> Unit,
    actions: @Composable () -> Unit,
    recoveryActions: @Composable () -> Unit,
) {
    val shape = MaterialTheme.mioShapes.shapeFor(PreviewPanelCorner)
    val allowsBlur = LocalSurfaceEngine.current.allowsBlur
    Box(modifier.clip(shape)) {
        val blur = allowsBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && image.source != null
        if (blur) {
            MediaImageThumbnail(
                source = image.source,
                description = null,
                modifier = Modifier.matchParentSize().styleBlur(PreviewPanelBlur, BlurredEdgeTreatment(shape)),
                isolated = isolated,
                scale = ContentScale.Crop,
            )
        }
        val scrim = MaterialTheme.styleColors.colorScheme.scrim
        val onScrim = MaterialTheme.extendColors.onScrim
        Box(
            Modifier
                .matchParentSize()
                .surface(mediaScrimSurface(scrim.copy(alpha = if (blur) 0.72f else 0.84f)), RectangleShape),
        )
        CompositionLocalProvider(LocalContentColor provides onScrim) {
            Column(Modifier.padding(Dimens.spacingM)) {
                Text(
                    title ?: stringResource(R.string.media_image),
                    modifier = titleModifier,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                url()
                actions()
                problem?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                val instant = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
                AnimatedVisibility(
                    visible = expanded,
                    enter = if (instant) {
                        EnterTransition.None
                    } else {
                        expandVertically(mioTween(PreviewDetailsTransitionMillis)) + fadeIn(mioTween(PreviewDetailsTransitionMillis))
                    },
                    exit = if (instant) {
                        ExitTransition.None
                    } else {
                        shrinkVertically(mioTween(PreviewDetailsTransitionMillis)) + fadeOut(mioTween(PreviewDetailsTransitionMillis))
                    },
                ) { PreviewDetails(image.info, link, recoveryActions) }
            }
        }
    }
}

@Composable
private fun PreviewDetails(info: MediaImageInfo?, link: MediaLink?, recoveryActions: @Composable () -> Unit) {
    val context = LocalContext.current
    val unknown = stringResource(R.string.media_unknown)
    val resolution = info?.size?.let { stringResource(R.string.media_resolution, it.width, it.height) }
    val format = info?.mime?.removePrefix("image/")?.uppercase()
    val size = info?.sizeBytes?.let { Formatter.formatShortFileSize(context, it) }
    val specification = listOfNotNull(resolution, format, size).joinToString(" · ").ifEmpty { unknown }
    val timeLabel = when (info?.timeKind) {
        MediaImageTime.Message -> R.string.media_message_time
        MediaImageTime.Modified -> R.string.media_modified
        else -> R.string.media_created
    }
    val hash = info?.sha256?.takeUnless { it.isBlank() }?.let {
        if (it.length > HashPrefixLength) "${it.take(HashPrefixLength)}…" else it
    }
    Column {
        MioDivider(Modifier.padding(bottom = Dimens.spacingS), color = MaterialTheme.extendColors.onScrim.copy(alpha = 0.18f))
        Column(
            Modifier.heightIn(max = PreviewDetailsHeight).verticalScroll(rememberScrollState()),
        ) {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    info?.originalFileName?.takeUnless { it.isBlank() }?.let {
                        PreviewDetailRow(R.string.media_original_filename, it)
                    }
                    PreviewDetailRow(R.string.media_specification, specification)
                    PreviewDetailRow(timeLabel, info?.time?.let(::formatImageTime) ?: unknown)
                    PreviewDetailRow(
                        R.string.media_local_original,
                        stringResource(if (info?.localFile == null) R.string.media_local_absent else R.string.media_local_present),
                    )
                    PreviewDetailRow(R.string.media_hash, hash ?: unknown)
                    link?.expiresAt?.let {
                        PreviewDetailRow(R.string.media_expiration, formatImageTime(it.toEpochMilli()))
                    }
                    info?.description?.takeUnless { it.isBlank() }?.let {
                        PreviewDetailRow(R.string.media_description, it)
                    }
                }
            }
            recoveryActions()
        }
    }
}

@Composable
private fun PreviewDetailRow(label: Int, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        val style = MaterialTheme.typography.bodySmall
        Text(
            stringResource(label),
            Modifier.weight(0.36f),
            color = MaterialTheme.extendColors.onScrim.copy(alpha = 0.76f),
            style = style,
        )
        Text(value, Modifier.weight(0.64f), textAlign = TextAlign.End, style = style)
    }
}
