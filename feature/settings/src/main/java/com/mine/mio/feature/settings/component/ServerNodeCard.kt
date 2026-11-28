package com.mine.mio.feature.settings.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.AppPopoverState
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors

private val NodeSelectorSize = 40.dp
private val NodeSelectorIconSize = 18.dp
private val NodeSelectorStrokeWidth = 1.dp
private val NodeSpinnerStrokeWidth = 2.dp

// 服务器节点公共列表卡：复用 EntityCard + 自定义外观同款「左点选 / 中进编辑 / 右三点删除」交互与选中提亮。
@Composable
internal fun ServerNodeCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    switching: Boolean,
    selectDescription: String,
    onSelect: () -> Unit,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val pageScheme = MaterialTheme.colorScheme
    val dark = LocalDarkMode.current
    val selectedScheme = remember(pageScheme, dark) {
        pageScheme.copy(surfaceBright = selectedThemeCardColor(pageScheme.surfaceBright, dark))
    }
    val cardScheme = if (selected) selectedScheme else pageScheme
    MaterialTheme(colorScheme = cardScheme) {
        EntityCard(
            title = title,
            subtitle = subtitle,
            onClick = onClick,
            modifier = modifier,
            leading = {
                ServerNodeSelector(
                    selected = selected,
                    switching = switching,
                    description = selectDescription,
                    onSelect = onSelect,
                )
            },
            trailing = onDelete?.let { deleteAction ->
                { ServerNodeMoreMenu(onDelete = deleteAction) }
            },
        )
    }
}

@Composable
private fun ServerNodeSelector(
    selected: Boolean,
    switching: Boolean,
    description: String,
    onSelect: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val containerColor = when {
        selected -> scheme.primary
        else -> scheme.surfaceContainerHigh
    }
    Box(
        modifier = Modifier
            .size(NodeSelectorSize)
            .clip(CircleShape)
            .background(containerColor)
            .then(
                if (selected) Modifier
                else Modifier.border(NodeSelectorStrokeWidth, scheme.outlineVariant, CircleShape),
            )
            .selectable(
                selected = selected,
                enabled = !switching,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        when {
            switching -> CircularProgressIndicator(
                modifier = Modifier.size(NodeSelectorIconSize),
                strokeWidth = NodeSpinnerStrokeWidth,
                color = if (selected) scheme.onPrimary else scheme.primary,
            )
            selected -> Icon(
                imageVector = AppIcons.Settings_Check,
                contentDescription = null,
                tint = scheme.onPrimary,
                modifier = Modifier.size(NodeSelectorIconSize),
            )
            else -> Icon(
                imageVector = AppIcons.Settings_Server,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(NodeSelectorIconSize),
            )
        }
    }
}

@Composable
private fun ServerNodeMoreMenu(
    onDelete: () -> Unit,
    menu: AppPopoverState = rememberAppPopoverState(),
) {
    AppPopover(state = menu) {
        IconButton(onClick = menu::toggle) {
            Icon(AppIcons.More_Vertical, contentDescription = stringResource(DesignR.string.common_more))
        }
        DropdownMenu(
            expanded = menu.expanded,
            onDismissRequest = menu::dismiss,
            properties = PopupProperties(
                focusable = false,
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
            ),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(DesignR.string.common_delete), color = MaterialTheme.textColors.danger) },
                onClick = {
                    menu.dismiss()
                    onDelete()
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ServerNodeCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            ServerNodeCard(
                title = "本机",
                subtitle = "当前使用中",
                selected = true,
                switching = false,
                selectDescription = "切换到本机",
                onSelect = {},
                onClick = {},
            )
            ServerNodeCard(
                title = "云端 Linux",
                subtitle = "http://1.117.60.57:8765 · Linux",
                selected = false,
                switching = false,
                selectDescription = "切换到云端 Linux",
                onSelect = {},
                onClick = {},
                onDelete = {},
            )
        }
    }
}
