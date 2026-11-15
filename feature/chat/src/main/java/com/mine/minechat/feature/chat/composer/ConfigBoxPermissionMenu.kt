package com.mine.minechat.feature.chat.composer

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.model.SessionPermission
import com.mine.minechat.feature.chat.R

// AppPopover lives in ConfigBoxMenus and owns the shared anchor and dismissal layer.
@Composable
internal fun ConfigBoxPermissionMenu(
    open: Boolean,
    controls: PermissionControls,
    close: () -> Unit,
) {
    DropdownMenu(
        expanded = open,
        onDismissRequest = close,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
    ) {
        SessionPermission.entries.forEach { mode ->
            val name = permissionLabel(mode)
            DropdownMenuItem(
                text = {
                    Text(if (controls.state.mode == mode) stringResource(R.string.chat_permission_current, name) else name)
                },
                enabled = controls.enabled,
                onClick = {
                    close()
                    if (mode != controls.state.mode) controls.select(mode)
                },
            )
        }
        val note = when {
            !controls.enabled -> stringResource(R.string.chat_permission_new_chat)
            controls.state.stopping -> stringResource(R.string.chat_permission_stopping)
            else -> storageLabel(controls.state.storage)
        }
        DropdownMenuItem(text = { Text(note) }, enabled = false, onClick = {})
    }
}
