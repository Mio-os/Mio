package com.mine.mio.feature.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntitySelectCircle
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.feature.settings.component.formatSurfacePackSummary
import org.koin.androidx.compose.koinViewModel

private val addIconSize = 18.dp
private val addLabelGap = 4.dp
private val emptySectionPadding = 24.dp

// 表面材质包管理页：内置 3 包（纯色 / 质感 / 玻璃）+ 自定义材质包列表，全走单轨统一配方数据
@Composable
fun SettingsSurfacePackConfigScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onCreateClick: (templateId: String) -> Unit = {},
    onEditClick: (packId: String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var deletingPack by remember { mutableStateOf<SurfacePackRecipe?>(null) }

    SettingsSurfacePackConfigContent(
        activePackId = uiState.surfacePackId,
        customPacks = uiState.customSurfacePacks,
        onBack = onBack,
        onPackSelect = viewModel::onSurfacePackSelect,
        onCreateClick = onCreateClick,
        onEditClick = onEditClick,
        onDeleteRequest = { deletingPack = it },
    )

    deletingPack?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.settings_surface_pack_delete_title),
            message = stringResource(R.string.settings_surface_pack_delete_message),
            onDismiss = { deletingPack = null },
            onConfirm = {
                viewModel.onDeleteCustomSurfacePack(target.id)
                deletingPack = null
            },
        )
    }
}

@Composable
private fun SettingsSurfacePackConfigContent(
    activePackId: String,
    customPacks: List<SurfacePackRecipe>,
    onBack: () -> Unit,
    onPackSelect: (String) -> Unit,
    onCreateClick: (templateId: String) -> Unit,
    onEditClick: (packId: String) -> Unit,
    onDeleteRequest: (SurfacePackRecipe) -> Unit,
) {
    val activePack = SurfacePackRecipes.resolve(activePackId, customPacks)
    SettingsPage(
        title = stringResource(R.string.settings_surface_pack_title),
        onBack = onBack,
    ) {
        CardGroup(title = { Text(stringResource(R.string.settings_surface_pack_builtin)) }) {
            SurfacePackRecipes.builtIn.forEach { pack ->
                val selected = pack.id == activePack.id
                item(
                    onClick = { onPackSelect(pack.id) },
                    leadingContent = {
                        EntitySelectCircle(
                            selected = selected,
                            unselectedIcon = AppIcons.Settings_Ui,
                            contentDescription = pack.name,
                            onSelect = { onPackSelect(pack.id) },
                        )
                    },
                    headlineContent = { ScrollableSingleLineText(text = pack.name) },
                    supportingContent = { ScrollableSingleLineText(text = formatSurfacePackSummary(pack)) },
                    trailingContent = {
                        IconButton(onClick = { onCreateClick(pack.id) }) {
                            Icon(
                                imageVector = AppIcons.Chat_CopyOutline,
                                contentDescription = stringResource(R.string.settings_surface_pack_copy_action),
                            )
                        }
                    },
                )
            }
        }

        CardGroup(
            title = { Text(stringResource(R.string.settings_surface_pack_custom)) },
            titleAction = {
                FilledTonalButton(onClick = { onCreateClick(activePack.id) }) {
                    Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(addIconSize))
                    Spacer(Modifier.width(addLabelGap))
                    Text(stringResource(R.string.settings_add_theme))
                }
            },
        ) {
            if (customPacks.isEmpty()) {
                item(
                    headlineContent = {
                        EmptyStateHint(
                            text = stringResource(R.string.settings_surface_pack_empty),
                            modifier = Modifier.padding(vertical = emptySectionPadding),
                        )
                    },
                )
            } else {
                customPacks.forEach { pack ->
                    val selected = pack.id == activePack.id
                    item(
                        onClick = { onPackSelect(pack.id) },
                        leadingContent = {
                            EntitySelectCircle(
                                selected = selected,
                                unselectedIcon = AppIcons.Settings_Ui,
                                contentDescription = pack.name,
                                onSelect = { onPackSelect(pack.id) },
                            )
                        },
                        headlineContent = { ScrollableSingleLineText(text = pack.name) },
                        supportingContent = {
                            ScrollableSingleLineText(text = formatSurfacePackSummary(pack))
                        },
                        trailingContent = {
                            Row {
                                IconButton(onClick = { onEditClick(pack.id) }) {
                                    Icon(AppIcons.Settings_Edit, contentDescription = null)
                                }
                                IconButton(onClick = { onDeleteRequest(pack) }) {
                                    Icon(
                                        imageVector = AppIcons.Settings_Delete,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsSurfacePackConfigScreenPreview() {
    MioTheme {
        SettingsSurfacePackConfigContent(
            activePackId = "custom-1",
            customPacks = listOf(
                SurfacePackRecipe(
                    id = "custom-1",
                    name = "轻透冰雾",
                    baseKind = SurfaceBaseKind.Glass,
                    opacity = 0.65f,
                    blurPx = 22f,
                    borderOpacity = 0.8f,
                ),
            ),
            onBack = {},
            onPackSelect = {},
            onCreateClick = {},
            onEditClick = {},
            onDeleteRequest = {},
        )
    }
}
