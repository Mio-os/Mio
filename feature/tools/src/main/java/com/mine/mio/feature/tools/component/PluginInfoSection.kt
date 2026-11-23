package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.feature.tools.R

private val PermissionChipCorner = 8.dp
private val PermissionChipPaddingH = 10.dp
private val PermissionChipPaddingV = 4.dp

// 插件元数据分组：版本、随包技能 + 三档语义着色权限标签卡。
@Composable
internal fun PluginInfoSection(
    version: String,
    skillNames: List<String>,
    permissionKeys: List<String>,
    modifier: Modifier = Modifier,
) {
    val permissions = PluginPermission.resolveAll(permissionKeys)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        CardGroup(title = { Text(stringResource(R.string.tools_plugin_section_info)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.tools_plugin_version_label)) },
                trailingContent = {
                    Text(
                        text = "v$version",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                },
            )
            if (skillNames.isNotEmpty()) {
                item(
                    headlineContent = { Text(stringResource(R.string.tools_plugin_skills_label)) },
                    trailingContent = {
                        Text(
                            text = skillNames.joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.textColors.secondary,
                        )
                    },
                )
            }
            if (permissions.isEmpty()) {
                item(
                    headlineContent = { Text(stringResource(R.string.tools_plugin_install_permissions_label)) },
                    trailingContent = {
                        Text(
                            text = stringResource(R.string.tools_plugin_no_permission),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.textColors.secondary,
                        )
                    },
                )
            }
        }
        if (permissions.isNotEmpty()) {
            PluginPermissionsCard(permissions)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginPermissionsCard(permissions: List<PluginPermission>) {
    val shape = RoundedCornerShape(Dimens.cardGroupCorner)
    Surface(
        shape = shape,
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerLow), shape),
    ) {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Text(
                text = stringResource(R.string.tools_plugin_install_permissions_label),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                permissions.forEach { perm -> PermissionTierPill(perm) }
            }
        }
    }
}

@Composable
private fun PermissionTierPill(permission: PluginPermission) {
    val (bg, fg) = when (permission.tier) {
        PluginPermissionTier.HIGH_RISK ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        PluginPermissionTier.PRIVACY ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        PluginPermissionTier.STANDARD ->
            MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(PermissionChipCorner),
        color = bg,
    ) {
        Text(
            text = permission.title,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            modifier = Modifier.padding(horizontal = PermissionChipPaddingH, vertical = PermissionChipPaddingV),
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun PluginInfoSectionPreview() {
    MioTheme {
        PluginInfoSection(
            version = "2.0.1",
            skillNames = listOf("telegram_style"),
            permissionKeys = listOf("http", "runtime", "agent.send", "sessions.read", "sessions.write"),
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
