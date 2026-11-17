package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.SessionPermission
import com.mine.minechat.core.model.SessionPermissionState
import com.mine.minechat.feature.chat.R
import dev.chrisbanes.haze.HazeState

private val permissionMenuCorner = 20.dp
private val permissionCheckSize = 18.dp
private val permissionMenuElevation = 0.dp
private val permissionTextPadding = 12.dp
private val permissionDotRadius = 1.8.dp
private val permissionDotBorder = 0.7.dp

// AppPopover 由 ConfigBoxMenus 承载；表面与主菜单共享 Composer 配方及采样源。
@Composable
internal fun ConfigBoxPermissionMenu(
    open: Boolean,
    controls: PermissionControls,
    close: () -> Unit,
    surfaceStyle: SurfaceStyle,
    hazeState: HazeState?,
) {
    DropdownMenu(
        expanded = open,
        onDismissRequest = close,
        containerColor = Color.Transparent,
        tonalElevation = permissionMenuElevation,
        shadowElevation = permissionMenuElevation,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
    ) {
        PermissionMenuContent(controls, close, surfaceStyle, hazeState)
    }
}

@Composable
private fun PermissionMenuContent(
    controls: PermissionControls,
    close: () -> Unit,
    surfaceStyle: SurfaceStyle,
    hazeState: HazeState?,
) {
    Column(Modifier.surface(surfaceStyle, RoundedCornerShape(permissionMenuCorner), hazeState)) {
        SessionPermission.entries.forEach { mode ->
            val isSelected = controls.state.mode == mode
            DropdownMenuItem(
                text = { PermissionModeText(mode) },
                modifier = Modifier.semantics { selected = isSelected },
                leadingIcon = { PermissionModeIcon(mode) },
                trailingIcon = {
                    if (isSelected) Icon(
                        AppIcons.Settings_Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(permissionCheckSize),
                    )
                },
                enabled = controls.enabled,
                onClick = {
                    close()
                    if (!isSelected) controls.select(mode)
                },
            )
        }
        val note = when {
            !controls.enabled -> stringResource(R.string.chat_permission_new_chat)
            controls.state.stopping -> stringResource(R.string.chat_permission_stopping)
            else -> null
        }
        if (note != null) {
            Text(
                note,
                modifier = Modifier.padding(permissionTextPadding),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
    }
}

@Composable
private fun PermissionModeText(mode: SessionPermission) {
    val description = when (mode) {
        SessionPermission.PLAN -> R.string.chat_permission_plan_desc
        SessionPermission.GUARDED -> R.string.chat_permission_guarded_desc
        SessionPermission.FULL -> R.string.chat_permission_full_desc
    }
    Column {
        Text(permissionLabel(mode), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

@Composable
internal fun PermissionModeIcon(mode: SessionPermission) {
    val colors = MaterialTheme.extendColors
    val dot = when (mode) {
        SessionPermission.PLAN -> colors.green7
        SessionPermission.GUARDED -> Color.White
        SessionPermission.FULL -> colors.red6
    }
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    ConfigBoxIcon(
        AppIcons.Chat_Permission,
        Modifier.drawBehind {
            val radius = permissionDotRadius.toPx()
            drawCircle(outline, radius + permissionDotBorder.toPx())
            drawCircle(dot, radius)
        },
    )
}

@Preview(showBackground = true, widthDp = 320)
@Composable
private fun PermissionMenuPreview() {
    MineChatTheme {
        PermissionMenuContent(
            PermissionControls(SessionPermissionState(), true, {}), {},
            LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null), null,
        )
    }
}
