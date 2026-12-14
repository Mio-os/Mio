package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.feature.settings.R
import kotlin.math.roundToInt

// 第 1 层：外观明暗（全局共用，不归属任何单一 UI 风格或配色）
@Composable
internal fun VisualEnvironmentGroup(
    colorMode: ColorMode,
    onColorModeSelect: (ColorMode) -> Unit,
) {
    val modeLabel = stringResource(
        when (colorMode) {
            ColorMode.System -> R.string.settings_color_mode_system
            ColorMode.Light -> R.string.settings_color_mode_light
            ColorMode.Dark -> R.string.settings_color_mode_dark
        },
    )
    CardGroup(title = { Text(stringResource(R.string.settings_color_mode)) }) {
        item(
            leadingContent = { ColorModeIcon(colorMode = colorMode) },
            headlineContent = { Text(stringResource(R.string.settings_color_mode)) },
            supportingContent = { Text(modeLabel) },
            trailingContent = {
                ColorModeChip(current = colorMode, onSelect = onColorModeSelect)
            },
        )
    }
}

// 第 2 层：UI 风格本体（迷你手机骨架预览卡）+ 当前风格专属「表面材质」子级配置（按风格独立记忆，零冗余列表）
@Composable
internal fun VisualStyleSection(
    styleKitId: String,
    activeSurfaceRecipe: SurfacePackRecipe,
    isSurfaceCustomized: Boolean,
    onStyleKitSelect: (String) -> Unit,
    onSurfacePresetSelect: (String) -> Unit,
    onUpdateStyleSurface: (SurfacePackRecipe) -> Unit,
    onResetStyleSurface: () -> Unit,
) {
    val activeKit = MioStyleKits.resolve(styleKitId)
    var tuningExpanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(
            text = stringResource(R.string.settings_sub_ui_style),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.link,
            modifier = Modifier.padding(
                start = Dimens.cardGroupTitleStart,
                top = Dimens.cardGroupTitleVertical,
                bottom = Dimens.spacingXs,
            ),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            MioStyleKits.builtIn.forEach { kit ->
                StyleKitWireframeCard(
                    kit = kit,
                    selected = kit.id == activeKit.id,
                    onClick = { onStyleKitSelect(kit.id) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.settings_surface_material_title)) },
                supportingContent = { Text(formatSurfacePackSummary(activeSurfaceRecipe)) },
                trailingContent = {
                    StyleSurfaceKindSelector(
                        supportedKinds = activeKit.surfaceCapabilities.supportedKinds,
                        currentKind = activeSurfaceRecipe.baseKind,
                        onSelectPreset = onSurfacePresetSelect,
                    )
                },
            )
            expandableItem(
                expanded = tuningExpanded,
                onExpandedChange = { tuningExpanded = it },
                headlineContent = { Text(stringResource(R.string.settings_surface_tuning_title)) },
                supportingContent = {
                    Text(
                        stringResource(
                            if (isSurfaceCustomized) {
                                R.string.settings_surface_tuning_customized_desc
                            } else {
                                R.string.settings_surface_tuning_desc
                            },
                        ),
                    )
                },
                trailingContent = if (isSurfaceCustomized) {
                    { ValuePill(text = stringResource(R.string.settings_surface_customized_badge)) }
                } else {
                    null
                },
            ) {
                StyleSurfaceTuningContent(
                    recipe = activeSurfaceRecipe,
                    isCustomized = isSurfaceCustomized,
                    onUpdate = onUpdateStyleSurface,
                    onReset = onResetStyleSurface,
                )
            }
        }
    }
}

@Composable
private fun StyleSurfaceKindSelector(
    supportedKinds: List<SurfaceBaseKind>,
    currentKind: SurfaceBaseKind,
    onSelectPreset: (String) -> Unit,
) {
    SlideSelectChip(
        order = supportedKinds,
        current = currentKind,
        onSelect = { kind ->
            val presetId = when (kind) {
                SurfaceBaseKind.Solid -> SurfacePackRecipes.ID_CLEAN
                SurfaceBaseKind.Grain -> SurfacePackRecipes.ID_GRAIN
                SurfaceBaseKind.Glass -> SurfacePackRecipes.ID_GLASS
            }
            onSelectPreset(presetId)
        },
        label = { kind ->
            stringResource(
                when (kind) {
                    SurfaceBaseKind.Solid -> R.string.settings_item_surface_style_plain
                    SurfaceBaseKind.Grain -> R.string.settings_item_surface_style_texture
                    SurfaceBaseKind.Glass -> R.string.settings_item_surface_style_glass
                },
            )
        },
    )
}

@Composable
private fun StyleSurfaceTuningContent(
    recipe: SurfacePackRecipe,
    isCustomized: Boolean,
    onUpdate: (SurfacePackRecipe) -> Unit,
    onReset: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        SurfacePackPreviewCard(recipe = recipe)

        SurfaceTuningSliderRow(
            label = stringResource(R.string.settings_surface_pack_opacity),
            valueText = "${(recipe.opacity * 100f).roundToInt()}%",
            value = recipe.opacity,
            valueRange = 0.45f..1f,
            onValueChange = { onUpdate(recipe.copy(opacity = it)) },
        )

        if (recipe.baseKind == SurfaceBaseKind.Glass) {
            SurfaceTuningSliderRow(
                label = stringResource(R.string.settings_surface_pack_blur),
                valueText = "${recipe.blurPx.roundToInt()}dp",
                value = recipe.blurPx.coerceIn(4f, 32f),
                valueRange = 4f..32f,
                onValueChange = { onUpdate(recipe.copy(blurPx = it)) },
            )
        }

        if (recipe.baseKind == SurfaceBaseKind.Grain) {
            SurfaceTuningSliderRow(
                label = stringResource(R.string.settings_surface_pack_grain),
                valueText = "${(recipe.grainOpacity * 100f).roundToInt()}%",
                value = recipe.grainOpacity.coerceIn(0.05f, 0.40f),
                valueRange = 0.05f..0.40f,
                onValueChange = { onUpdate(recipe.copy(grainOpacity = it)) },
            )
        }

        SurfaceTuningSliderRow(
            label = stringResource(R.string.settings_surface_pack_border),
            valueText = "${(recipe.borderOpacity * 100f).roundToInt()}%",
            value = recipe.borderOpacity,
            valueRange = 0f..1f,
            onValueChange = { onUpdate(recipe.copy(borderOpacity = it)) },
        )

        if (isCustomized) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onReset) {
                    Text(text = stringResource(R.string.settings_surface_reset_default))
                }
            }
        }
        Spacer(modifier = Modifier.height(Dimens.spacingXs))
    }
}

@Composable
private fun SurfaceTuningSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.primary,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun VisualStyleSectionPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            VisualEnvironmentGroup(colorMode = ColorMode.System, onColorModeSelect = {})
            VisualStyleSection(
                styleKitId = MioStyleKits.ID_CLASSIC,
                activeSurfaceRecipe = SurfacePackRecipes.Grain,
                isSurfaceCustomized = true,
                onStyleKitSelect = {},
                onSurfacePresetSelect = {},
                onUpdateStyleSurface = {},
                onResetStyleSurface = {},
            )
        }
    }
}
