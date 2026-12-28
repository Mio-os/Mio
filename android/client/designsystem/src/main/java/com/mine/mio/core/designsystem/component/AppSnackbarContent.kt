package com.mine.mio.core.designsystem.component

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

internal const val SnackbarCollapsedMaxLines = 2
internal val SnackbarBadgeSurfaceSlot: SurfaceSlot = SurfaceSlot.DialogInset

@Composable
internal fun AppSnackbarContent(
    message: String,
    type: AppSnackbarType,
    onOpenDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = snackbarSurface(type)
    val accentColor = snackbarAccentColor(type)
    val shape = MaterialTheme.mioShapes.shapeFor(Dimens.snackbarCornerRadius)
    var overflowed by remember(message) { mutableStateOf(false) }
    val tapModifier = if (overflowed) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClick = onOpenDetail,
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .widthIn(max = Dimens.snackbarMaxWidth)
            .surface(style, shape)
            .clip(shape)
            .then(tapModifier),
    ) {
        CompositionLocalProvider(LocalContentColor provides accentColor) {
            Row(
                modifier = Modifier.padding(
                    horizontal = Dimens.snackbarHPadding,
                    vertical = Dimens.snackbarVPadding,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.snackbarContentGap),
            ) {
                SnackbarStatusBadge(type = type, accentColor = accentColor)
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = SnackbarCollapsedMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { overflowed = it.hasVisualOverflow },
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (overflowed) {
                    SnackbarDetailChip(
                        accentColor = accentColor,
                        onClick = onOpenDetail,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SnackbarDetailDialog(
    message: String,
    type: AppSnackbarType,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val accentColor = snackbarAccentColor(type)
    val titleRes = when (type) {
        AppSnackbarType.Success -> R.string.snackbar_detail_title_success
        AppSnackbarType.Error -> R.string.snackbar_detail_title_error
    }
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.snackbarContentGap),
            ) {
                SnackbarStatusBadge(type = type, accentColor = accentColor)
                Text(text = stringResource(titleRes))
            }
        },
        text = {
            Box(
                modifier = Modifier
                    .heightIn(max = Dimens.snackbarDetailMaxHeight)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        dismissButton = {
            MioTextButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("mio-notice", message))
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.snackbar_copy))
            }
        },
        confirmButton = {
            MioTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
}

@Composable
private fun SnackbarStatusBadge(
    type: AppSnackbarType,
    accentColor: Color,
) {
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val badgeSurface = LocalSurfaceEngine.current.surface(SnackbarBadgeSurfaceSlot, null)
    Box(
        modifier = Modifier
            .size(Dimens.snackbarBadgeSize)
            .surface(badgeSurface, pillShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(
                when (type) {
                    AppSnackbarType.Success -> MioIconKey.Check
                    AppSnackbarType.Error -> MioIconKey.Close
                },
            ),
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(Dimens.snackbarBadgeIconSize),
        )
    }
}

@Composable
private fun SnackbarDetailChip(
    accentColor: Color,
    onClick: () -> Unit,
) {
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val chipSurface = LocalSurfaceEngine.current.surface(SnackbarBadgeSurfaceSlot, null)
    Text(
        text = stringResource(R.string.snackbar_view),
        style = MaterialTheme.typography.labelMedium,
        color = accentColor,
        modifier = Modifier
            .surface(chipSurface, pillShape)
            .clip(pillShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(
                horizontal = Dimens.snackbarActionHPadding,
                vertical = Dimens.snackbarActionVPadding,
            ),
    )
}

// 选用高对比语义档（green9 / red8），配合中性不透明内嵌槽 SnackbarBadgeSurfaceSlot（DialogInset）：
// 在全部内置与试金石风格包（明/暗双模式）下均杜绝原风主色串色与 M3E TertiaryContainer 撞色，稳定满足 WCAG >= 4.5:1。
@Composable
internal fun snackbarAccentColor(type: AppSnackbarType): Color = when (type) {
    AppSnackbarType.Success -> MaterialTheme.extendColors.green9
    AppSnackbarType.Error -> MaterialTheme.extendColors.red8
}

@Composable
internal fun snackbarSurface(type: AppSnackbarType) = LocalSurfaceEngine.current.surface(
    when (type) {
        AppSnackbarType.Success -> SurfaceSlot.SnackbarSuccess
        AppSnackbarType.Error -> SurfaceSlot.SnackbarError
    },
    null,
)
