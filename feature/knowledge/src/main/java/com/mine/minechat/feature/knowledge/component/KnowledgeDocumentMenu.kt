package com.mine.minechat.feature.knowledge.component

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.rememberAppPopoverState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.knowledge.R

@Composable
internal fun KnowledgeDocumentMenu(
    canRetry: Boolean,
    onRename: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    val menu = rememberAppPopoverState()
    AppPopover(state = menu) {
        IconButton(onClick = menu::toggle) {
            Icon(AppIcons.More_Vertical, contentDescription = stringResource(R.string.knowledge_doc_more))
        }
        DropdownMenu(
            expanded = menu.expanded,
            onDismissRequest = menu::dismiss,
            properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.knowledge_doc_rename)) },
                onClick = { menu.dismiss(); onRename() },
            )
            if (canRetry) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.knowledge_doc_retry)) },
                    onClick = { menu.dismiss(); onRetry() },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.knowledge_delete), color = MaterialTheme.textColors.danger) },
                onClick = { menu.dismiss(); onDelete() },
            )
        }
    }
}
