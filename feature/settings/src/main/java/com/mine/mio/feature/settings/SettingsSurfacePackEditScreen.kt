package com.mine.mio.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.feature.settings.component.SurfaceBaseKindChip
import com.mine.mio.feature.settings.component.SurfacePackPreviewCard
import org.koin.androidx.compose.koinViewModel
import kotlin.math.roundToInt

// 新建 / 复制改版 / 编辑自定义材质包页：
// 顶部挂真实 SurfaceEngine 实时预览卡，下方仅展示当前基底真实生效的光学滑条（零死控件）。
@Composable
fun SettingsSurfacePackEditScreen(
    packId: String? = null,
    templateId: String? = null,
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isEditing = packId != null
    val editingPack = uiState.customSurfacePacks.firstOrNull { it.id == packId }

    if (isEditing && editingPack == null) {
        SettingsPage(
            title = stringResource(R.string.settings_surface_pack_edit),
            onBack = onBack,
        ) {}
        return
    }

    val initialRecipe = remember(editingPack?.id, templateId) {
        if (editingPack != null) {
            editingPack
        } else {
            val base = SurfacePackRecipes.resolve(
                packId = templateId ?: uiState.surfacePackId,
                customPacks = uiState.customSurfacePacks,
            )
            base.copy(
                id = "",
                name = "${base.name} · 改版",
                builtIn = false,
            )
        }
    }

    SettingsSurfacePackEditContent(
        isEditing = isEditing,
        initialRecipe = initialRecipe,
        onBack = onBack,
        onSave = { recipe ->
            viewModel.onSaveCustomSurfacePack(recipe)
            onBack()
        },
    )
}

@Composable
private fun SettingsSurfacePackEditContent(
    isEditing: Boolean,
    initialRecipe: SurfacePackRecipe,
    onBack: () -> Unit,
    onSave: (SurfacePackRecipe) -> Unit,
) {
    var draft by remember(initialRecipe.id, initialRecipe.name) {
        mutableStateOf(initialRecipe.copy(builtIn = false).normalized())
    }

    SettingsPage(
        title = stringResource(
            if (isEditing) R.string.settings_surface_pack_edit else R.string.settings_surface_pack_create,
        ),
        onBack = onBack,
    ) {
        SurfacePackPreviewCard(recipe = draft)

        EditorTextField(
            label = stringResource(R.string.settings_surface_pack_name),
            value = draft.name,
            onValueChange = { draft = draft.copy(name = it) },
        )

        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.settings_surface_pack_base_kind)) },
                trailingContent = {
                    SurfaceBaseKindChip(
                        current = draft.baseKind,
                        onSelect = { nextKind ->
                            draft = draft.copy(
                                baseKind = nextKind,
                                blurPx = if (nextKind == SurfaceBaseKind.Glass) {
                                    if (draft.blurPx > 0f) draft.blurPx else 16f
                                } else 0f,
                                grainOpacity = if (nextKind == SurfaceBaseKind.Grain) {
                                    if (draft.grainOpacity > 0f) draft.grainOpacity else 0.2f
                                } else 0f,
                                opacity = when (nextKind) {
                                    SurfaceBaseKind.Solid -> draft.opacity.coerceAtLeast(0.92f)
                                    SurfaceBaseKind.Grain -> draft.opacity.coerceAtLeast(0.88f)
                                    SurfaceBaseKind.Glass -> draft.opacity.coerceAtMost(0.75f)
                                },
                            )
                        },
                    )
                },
            )
            item(
                headlineContent = {
                    RecipeSliderField(
                        label = stringResource(R.string.settings_surface_pack_opacity),
                        valueLabel = "${(draft.opacity * 100f).roundToInt()}%",
                        value = draft.opacity,
                        range = 0.45f..1f,
                        onValueChange = { draft = draft.copy(opacity = it) },
                    )
                },
            )
            if (draft.baseKind == SurfaceBaseKind.Glass) {
                item(
                    headlineContent = {
                        RecipeSliderField(
                            label = stringResource(R.string.settings_surface_pack_blur),
                            valueLabel = "${draft.blurPx.roundToInt()} dp",
                            value = draft.blurPx.coerceIn(4f, 32f),
                            range = 4f..32f,
                            onValueChange = { draft = draft.copy(blurPx = it.roundToInt().toFloat()) },
                        )
                    },
                )
            }
            if (draft.baseKind == SurfaceBaseKind.Grain) {
                item(
                    headlineContent = {
                        RecipeSliderField(
                            label = stringResource(R.string.settings_surface_pack_grain),
                            valueLabel = "${(draft.grainOpacity * 100f).roundToInt()}%",
                            value = draft.grainOpacity.coerceIn(0.05f, 0.40f),
                            range = 0.05f..0.40f,
                            onValueChange = { draft = draft.copy(grainOpacity = it) },
                        )
                    },
                )
            }
            item(
                headlineContent = {
                    RecipeSliderField(
                        label = stringResource(R.string.settings_surface_pack_border),
                        valueLabel = "${(draft.borderOpacity * 100f).roundToInt()}%",
                        value = draft.borderOpacity,
                        range = 0f..1f,
                        onValueChange = { draft = draft.copy(borderOpacity = it) },
                    )
                },
            )
        }

        Button(
            onClick = { onSave(draft.copy(builtIn = false).normalized()) },
            enabled = draft.name.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.settings_theme_save))
        }
    }
}

@Composable
private fun RecipeSliderField(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsSurfacePackEditScreenPreview() {
    MioTheme {
        SettingsSurfacePackEditContent(
            isEditing = false,
            initialRecipe = SurfacePackRecipes.Glass.copy(id = "", name = "轻透冰雾", builtIn = false),
            onBack = {},
            onSave = {},
        )
    }
}
