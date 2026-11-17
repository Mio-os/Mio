package com.mine.minechat.feature.datadetails.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.datadetails.GalleryDeleteConfirmation
import com.mine.minechat.feature.datadetails.R

@Composable
internal fun GalleryActions(
    selecting: Boolean,
    selectionCount: Int,
    hasImages: Boolean,
    busy: Boolean,
    onAdd: () -> Unit,
    onToggleSelection: () -> Unit,
    onDelete: () -> Unit,
    onSelectUnused: () -> Unit,
) {
    if (selecting) {
        TextButton(onClick = onSelectUnused, enabled = hasImages && !busy) {
            Text(stringResource(R.string.image_gallery_select_unused))
        }
        TextButton(onClick = onToggleSelection, enabled = !busy) {
            Text(stringResource(R.string.image_gallery_cancel))
        }
        IconButton(onClick = onDelete, enabled = selectionCount > 0 && !busy) {
            Icon(AppIcons.Settings_Delete, stringResource(R.string.image_gallery_delete_count, selectionCount),
                Modifier.size(Dimens.iconMedium))
        }
    } else {
        TextButton(onClick = onToggleSelection, enabled = hasImages && !busy) {
            Text(stringResource(R.string.image_gallery_select))
        }
        IconButton(onClick = onAdd, enabled = !busy) {
            Icon(AppIcons.Add, stringResource(R.string.image_gallery_add), Modifier.size(Dimens.iconMedium))
        }
    }
}

@Composable
internal fun GalleryDeleteDialog(
    confirmation: GalleryDeleteConfirmation,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.image_gallery_delete_count, confirmation.references.size)) },
        text = { Text(stringResource(R.string.image_gallery_delete_effect, confirmation.sessions)) },
        confirmButton = {
            TextButton(onClick = onDelete) { Text(stringResource(R.string.image_gallery_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.image_gallery_cancel)) }
        },
    )
}
