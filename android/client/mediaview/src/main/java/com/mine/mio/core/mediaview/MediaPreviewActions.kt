package com.mine.mio.core.mediaview

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaRepository
import kotlinx.coroutines.launch
import com.mine.mio.core.designsystem.theme.mioSpacing

private val PreviewUrlMinHeight = 48.dp

@Composable
internal fun MediaPreviewUrlRow(
    info: MediaImageInfo?,
    link: MediaLink?,
    valid: Boolean,
    connected: Boolean,
    working: Boolean,
    onRefresh: () -> Unit,
) {
    val currentLink = link?.takeIf { valid }
    val url = currentLink?.url ?: info?.sourceUrl
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().heightIn(min = PreviewUrlMinHeight),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val style = MaterialTheme.typography.bodySmall
        Text(stringResource(R.string.media_public_url), style = style)
        if (url != null) {
            ScrollableSingleLineText(
                text = url,
                modifier = Modifier.weight(1f),
                style = style,
                color = MaterialTheme.extendColors.onScrim.copy(alpha = 0.88f),
            )
            MediaPreviewAction(R.string.media_copy_url, {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("URL", url))) }
            })
        } else {
            val status = if (link != null) R.string.media_url_expired else R.string.media_url_missing
            Text(
                stringResource(status),
                Modifier.weight(1f),
                style = style,
                color = MaterialTheme.extendColors.onScrim.copy(alpha = 0.76f),
            )
            if (info?.hasCloudObject == true || connected && info?.localFile != null) {
                val actionLabel = when {
                    working && link == null -> R.string.media_creating_url
                    working -> R.string.media_refreshing_url
                    link == null -> R.string.media_create_url
                    else -> R.string.media_refresh_url
                }
                MediaPreviewAction(actionLabel, onRefresh, enabled = !working)
            }
        }
    }
}

@Composable
internal fun MediaPreviewPrimaryActions(
    repository: MediaRepository,
    reference: String,
    image: MediaImageState,
    expanded: Boolean,
    onToggleDetails: () -> Unit,
    onSaved: () -> Unit,
    onFailure: () -> Unit,
) {
    val canSave = image.source != null
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MediaPreviewAction(
            if (expanded) R.string.media_details_hide else R.string.media_details,
            onToggleDetails,
            modifier = Modifier.weight(1f),
        )
        MediaFileButton(
            R.string.media_download,
            image.info?.mime ?: "application/octet-stream",
            prepare = {
                val file = repository.saveLocal(reference)
                MediaExport(file.name) { output -> file.inputStream().use { it.copyTo(output) } }
            },
            onSaved = onSaved,
            onFailure = onFailure,
            modifier = Modifier.weight(1f),
            enabled = canSave,
        )
        MediaFileButton(
            R.string.media_export_base64,
            "text/plain",
            prepare = {
                val file = repository.saveLocal(reference)
                MediaExport("${file.nameWithoutExtension}.b64") { repository.exportBase64(reference, it) }
            },
            onSaved = onSaved,
            onFailure = onFailure,
            modifier = Modifier.weight(1f),
            enabled = canSave,
        )
    }
}

@Composable
internal fun MediaPreviewAction(
    label: Int,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val onScrim = MaterialTheme.extendColors.onScrim
    MioTextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = MaterialTheme.mioSpacing.xs),
        colors = ButtonDefaults.textButtonColors(
            contentColor = onScrim,
            disabledContentColor = onScrim.copy(alpha = 0.38f),
        ),
    ) {
        Text(stringResource(label))
    }
}
