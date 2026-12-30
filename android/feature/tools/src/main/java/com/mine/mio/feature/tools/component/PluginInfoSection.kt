package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.feature.tools.R

private val PermissionChipCorner = 8.dp
private val PermissionChipPaddingH = 10.dp
private val PermissionChipPaddingV = 4.dp

// 插件元数据分组：形态、版本、随包技能、附带 MCP 服务 + 三档语义着色权限标签卡。
@Composable
internal fun PluginInfoSection(
    version: String,
    skillNames: List<String>,
    permissionKeys: List<String>,
    modifier: Modifier = Modifier,
    hasMioExtension: Boolean = true,
    mcpServerNames: List<String> = emptyList(),
) {
    val resolvedKeys = permissionKeys.mapNotNull { key ->
        PluginPermission.fromKey(key)?.let { perm -> key to perm }
    }.distinctBy { it.first }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        CardGroup(title = { Text(stringResource(R.string.tools_plugin_section_info)) }) {
            item(
                headlineContent = { Text("插件形态") },
                trailingContent = {
                    Text(
                        text = if (hasMioExtension) "Mio QuickJS 扩展" else "纯社区插件 (Skills/MCP)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                },
            )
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
            if (mcpServerNames.isNotEmpty()) {
                item(
                    headlineContent = { Text("附带 MCP 服务") },
                    trailingContent = {
                        Text(
                            text = mcpServerNames.joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.textColors.secondary,
                        )
                    },
                )
            }
            if (resolvedKeys.isEmpty()) {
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
        if (resolvedKeys.isNotEmpty()) {
            PluginPermissionsCard(resolvedKeys)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginPermissionsCard(permissions: List<Pair<String, PluginPermission>>) {
    // 权限标签直接以分组标题 + 流式胶囊呈现，不套独立暗色气泡
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(
            text = stringResource(R.string.tools_plugin_install_permissions_label),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.link,
            modifier = Modifier.padding(start = Dimens.cardGroupTitleStart),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            modifier = Modifier.padding(horizontal = Dimens.cardGroupTitleStart),
        ) {
            permissions.forEach { (rawKey, perm) ->
                PermissionTierPill(label = PluginPermission.displayLabel(rawKey), tier = perm.tier)
            }
        }
    }
}

@Composable
private fun PermissionTierPill(label: String, tier: PluginPermissionTier) {
    val engine = LocalSurfaceEngine.current
    val (slot, fg) = when (tier) {
        PluginPermissionTier.HIGH_RISK ->
            SurfaceSlot.SnackbarError to MaterialTheme.textColors.danger
        PluginPermissionTier.PRIVACY ->
            SurfaceSlot.Badge to engine.badgeContentColor()
        PluginPermissionTier.STANDARD ->
            SurfaceSlot.ControlInset to MaterialTheme.styleColors.colorScheme.onSurfaceVariant
    }
    val shape = MaterialTheme.mioShapes.shapeFor(PermissionChipCorner)
    Box(
        modifier = Modifier.surface(engine.surface(slot, null), shape),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            modifier = Modifier
                .clip(shape)
                .padding(horizontal = PermissionChipPaddingH, vertical = PermissionChipPaddingV),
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
