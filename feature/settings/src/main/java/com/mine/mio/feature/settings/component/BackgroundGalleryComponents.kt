package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.feature.settings.R
import kotlin.math.roundToInt

private val BackgroundThumbSize = 40.dp
private val BackgroundThumbCorner = 8.dp
private val OpacitySliderWidth = 140.dp

@Composable
internal fun BackgroundGradientGroup(
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.settings_sub_background)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.settings_background_gradient)) },
            supportingContent = { Text(stringResource(R.string.settings_background_gradient_desc)) },
            trailingContent = { Switch(checked = checked, onCheckedChange = onToggle) },
        )
    }
}

@Composable
internal fun BackgroundGalleryGroup(
    settings: ChatBackgroundSettings,
    onSelectSolid: () -> Unit,
    onSelectImage: (String) -> Unit,
    onDeleteImage: (String) -> Unit,
    onAddClick: () -> Unit,
) {
    val solidSelected = !settings.useGradientBackground && settings.activeBackground.isBlank()
    CardGroup(title = { Text(stringResource(R.string.settings_background_gallery)) }) {
        item(
            onClick = onSelectSolid,
            leadingContent = {
                Icon(
                    imageVector = AppIcons.Settings_Theme,
                    contentDescription = null,
                    modifier = Modifier.size(Dimens.iconMedium),
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            headlineContent = { Text(stringResource(R.string.settings_background_solid_option)) },
            supportingContent = { Text(stringResource(R.string.settings_background_solid_desc)) },
            trailingContent = {
                if (solidSelected) ValuePill(text = stringResource(R.string.settings_background_active))
            },
        )
        settings.savedBackgrounds.forEach { path ->
            val selected = !settings.useGradientBackground && settings.activeBackground == path
            item(
                onClick = { onSelectImage(path) },
                leadingContent = {
                    AsyncImage(
                        model = path,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(BackgroundThumbSize)
                            .clip(RoundedCornerShape(BackgroundThumbCorner)),
                    )
                },
                headlineContent = {
                    Text(
                        text = path.substringAfterLast('/').ifBlank { path },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                    ) {
                        if (selected) ValuePill(text = stringResource(R.string.settings_background_active))
                        IconButton(onClick = { onDeleteImage(path) }) {
                            Icon(
                                imageVector = AppIcons.Settings_Delete,
                                contentDescription = stringResource(R.string.settings_background_remove_title),
                                modifier = Modifier.size(Dimens.iconMedium),
                            )
                        }
                    }
                },
            )
        }
        item(
            onClick = onAddClick,
            leadingContent = {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(Dimens.iconMedium),
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            headlineContent = { Text(stringResource(R.string.settings_background_add)) },
        )
    }
}

@Composable
internal fun BackgroundPreviewCard(background: String) {
    AsyncImage(
        model = background,
        contentDescription = null,
        contentScale = ContentScale.FillWidth,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dimens.cardGroupCorner)),
    )
}

@Composable
internal fun BackgroundOpacityGroup(
    opacity: Float,
    onOpacityChange: (Float) -> Unit,
) {
    CardGroup {
        item(
            headlineContent = { Text(stringResource(R.string.settings_background_opacity)) },
            supportingContent = { Text("${(opacity * 100).roundToInt()}%") },
            trailingContent = {
                Slider(
                    value = opacity,
                    onValueChange = onOpacityChange,
                    valueRange = 0f..1f,
                    modifier = Modifier.width(OpacitySliderWidth),
                )
            },
        )
    }
}

@Composable
internal fun AddBackgroundDialog(
    onPickPhoto: () -> Unit,
    onConfirmUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var showUrlDialog by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_background_add)) },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Button(onClick = onPickPhoto, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_background_photo))
                }
                OutlinedButton(onClick = { showUrlDialog = true }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_background_link))
                }
            }
        },
        confirmButton = {},
        dismissButton = {},
    )

    if (showUrlDialog) {
        TextInputDialog(
            title = stringResource(R.string.settings_background_url_title),
            value = url,
            onValueChange = { url = it },
            placeholder = stringResource(R.string.settings_background_url_hint),
            confirmLabel = stringResource(R.string.settings_background_save),
            confirmEnabled = url.isNotBlank(),
            onConfirm = {
                onConfirmUrl(url.trim())
                showUrlDialog = false
            },
            onDismiss = { showUrlDialog = false },
        )
    }
}
