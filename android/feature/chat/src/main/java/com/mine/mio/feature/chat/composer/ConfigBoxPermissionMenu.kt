package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.mine.mio.core.designsystem.component.MioDropdownMenuItem
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.feature.chat.R

private val permissionMenuCorner = 20.dp
private val permissionCheckSize = 18.dp
private val permissionTextPadding = 12.dp
private val permissionDotRadius = 1.8.dp
private val permissionDotBorder = 0.7.dp

// 权限模式二级菜单内容：由 ConfigBoxMenus 的 MorphPopup 统一承载毛玻璃/颗粒/描边外框。
@Composable
internal fun ConfigBoxPermissionRows(
    controls: PermissionControls,
    close: () -> Unit,
) {
    Column {
        SessionPermission.entries.forEach { mode ->
            val isSelected = controls.state.mode == mode
            MioDropdownMenuItem(
                text = { PermissionModeText(mode, isSelected) },
                modifier = Modifier.semantics { selected = isSelected },
                leadingIcon = { PermissionModeIcon(mode) },
                trailingIcon = {
                    if (isSelected) Icon(
                        LocalMioIconPack.current.resolve(MioIconKey.Check),
                        contentDescription = null,
                        tint = MaterialTheme.styleColors.colorScheme.primary,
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
private fun PermissionModeText(mode: SessionPermission, selected: Boolean) {
    val description = when (mode) {
        SessionPermission.PLAN -> R.string.chat_permission_plan_desc
        SessionPermission.GUARDED -> R.string.chat_permission_guarded_desc
        SessionPermission.FULL -> R.string.chat_permission_full_desc
    }
    Column {
        Text(
            text = permissionLabel(mode),
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.styleColors.colorScheme.primary else Color.Unspecified,
        )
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
        SessionPermission.GUARDED -> MaterialTheme.styleColors.colorScheme.surfaceBright
        SessionPermission.FULL -> colors.red6
    }
    val outline = MaterialTheme.styleColors.colorScheme.onSurfaceVariant
    ConfigBoxIcon(
        LocalMioIconPack.current.resolve(MioIconKey.Security),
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
    MioTheme {
        val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
        Column(Modifier.surface(style, LocalMioStyleKit.current.shapes.shapeFor(permissionMenuCorner), null)) {
            ConfigBoxPermissionRows(PermissionControls(SessionPermissionState(), true, {}), {})
        }
    }
}
