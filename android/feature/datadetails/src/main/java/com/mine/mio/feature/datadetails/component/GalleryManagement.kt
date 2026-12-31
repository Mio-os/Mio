package com.mine.mio.feature.datadetails.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.feature.datadetails.GalleryDeleteConfirmation
import com.mine.mio.feature.datadetails.R
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioIcons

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
    val iconPack = LocalMioIconPack.current
    if (selecting) {
        MioTextButton(onClick = onSelectUnused, enabled = hasImages && !busy) {
            Text(stringResource(R.string.image_gallery_select_unused))
        }
        MioTextButton(onClick = onToggleSelection, enabled = !busy) {
            Text(stringResource(R.string.image_gallery_cancel))
        }
        MioIconButton(onClick = onDelete, enabled = selectionCount > 0 && !busy) {
            Icon(
                iconPack.resolve(MioIconKey.Delete),
                stringResource(R.string.image_gallery_delete_count, selectionCount),
                Modifier.size(MaterialTheme.mioIcons.lg),
            )
        }
    } else {
        MioIconButton(onClick = onAdd, enabled = !busy) {
            Icon(
                iconPack.resolve(MioIconKey.Add),
                stringResource(R.string.image_gallery_add),
                Modifier.size(MaterialTheme.mioIcons.lg),
            )
        }
    }
}

@Composable
internal fun GalleryDeleteDialog(
    confirmation: GalleryDeleteConfirmation,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    ConfirmDeleteDialog(
        title = stringResource(R.string.image_gallery_delete_count, confirmation.references.size),
        message = stringResource(R.string.image_gallery_delete_effect, confirmation.sessions),
        onDismiss = onCancel,
        onConfirm = onDelete,
    )
}
