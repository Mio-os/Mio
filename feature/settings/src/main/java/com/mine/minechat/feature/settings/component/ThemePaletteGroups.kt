package com.mine.minechat.feature.settings.component

import androidx.annotation.StringRes
import com.mine.minechat.core.designsystem.theme.ThemeColorSlot
import com.mine.minechat.feature.settings.R

internal data class ThemePaletteItem(val slot: ThemeColorSlot, @StringRes val label: Int)
internal data class ThemePaletteBand(val colors: List<ThemePaletteItem>, @StringRes val title: Int? = null)
internal data class ThemePaletteGroup(@StringRes val title: Int, val bands: List<ThemePaletteBand>)

internal val themePaletteGroups = listOf(
    ThemePaletteGroup(
        title = R.string.settings_theme_primary_color,
        bands = listOf(
            ThemePaletteBand(
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.Primary, R.string.settings_theme_primary_color),
                    ThemePaletteItem(ThemeColorSlot.OnPrimary, R.string.settings_theme_slot_on_primary),
                    ThemePaletteItem(ThemeColorSlot.PrimaryContainer, R.string.settings_theme_slot_primary_container),
                    ThemePaletteItem(ThemeColorSlot.OnPrimaryContainer, R.string.settings_theme_slot_on_primary_container),
                    ThemePaletteItem(ThemeColorSlot.InversePrimary, R.string.settings_theme_slot_inverse_primary),
                ),
            ),
        ),
    ),
    ThemePaletteGroup(
        title = R.string.settings_theme_secondary_color,
        bands = listOf(
            ThemePaletteBand(
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.Secondary, R.string.settings_theme_secondary_color),
                    ThemePaletteItem(ThemeColorSlot.OnSecondary, R.string.settings_theme_slot_on_secondary),
                    ThemePaletteItem(ThemeColorSlot.SecondaryContainer, R.string.settings_theme_slot_secondary_container),
                    ThemePaletteItem(ThemeColorSlot.OnSecondaryContainer, R.string.settings_theme_slot_on_secondary_container),
                ),
            ),
        ),
    ),
    ThemePaletteGroup(
        title = R.string.settings_theme_tertiary_color,
        bands = listOf(
            ThemePaletteBand(
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.Tertiary, R.string.settings_theme_tertiary_color),
                    ThemePaletteItem(ThemeColorSlot.OnTertiary, R.string.settings_theme_slot_on_tertiary),
                    ThemePaletteItem(ThemeColorSlot.TertiaryContainer, R.string.settings_theme_slot_tertiary_container),
                    ThemePaletteItem(ThemeColorSlot.OnTertiaryContainer, R.string.settings_theme_slot_on_tertiary_container),
                ),
            ),
        ),
    ),
    ThemePaletteGroup(
        title = R.string.settings_theme_group_surfaces,
        bands = listOf(
            ThemePaletteBand(
                title = R.string.settings_theme_band_background,
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.Background, R.string.settings_theme_slot_background),
                    ThemePaletteItem(ThemeColorSlot.OnBackground, R.string.settings_theme_slot_on_background),
                    ThemePaletteItem(ThemeColorSlot.Surface, R.string.settings_theme_slot_surface),
                    ThemePaletteItem(ThemeColorSlot.OnSurface, R.string.settings_theme_slot_on_surface),
                    ThemePaletteItem(ThemeColorSlot.SurfaceVariant, R.string.settings_theme_slot_surface_variant),
                    ThemePaletteItem(ThemeColorSlot.OnSurfaceVariant, R.string.settings_theme_slot_on_surface_variant),
                ),
            ),
            ThemePaletteBand(
                title = R.string.settings_theme_band_surface_levels,
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.SurfaceContainerLowest, R.string.settings_theme_slot_surface_container_lowest),
                    ThemePaletteItem(ThemeColorSlot.SurfaceContainerLow, R.string.settings_theme_slot_surface_container_low),
                    ThemePaletteItem(ThemeColorSlot.SurfaceContainer, R.string.settings_theme_slot_surface_container),
                    ThemePaletteItem(ThemeColorSlot.SurfaceContainerHigh, R.string.settings_theme_slot_surface_container_high),
                    ThemePaletteItem(ThemeColorSlot.SurfaceContainerHighest, R.string.settings_theme_slot_surface_container_highest),
                ),
            ),
            ThemePaletteBand(
                title = R.string.settings_theme_band_surface_inverse,
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.SurfaceBright, R.string.settings_theme_slot_surface_bright),
                    ThemePaletteItem(ThemeColorSlot.SurfaceDim, R.string.settings_theme_slot_surface_dim),
                    ThemePaletteItem(ThemeColorSlot.InverseSurface, R.string.settings_theme_slot_inverse_surface),
                    ThemePaletteItem(ThemeColorSlot.InverseOnSurface, R.string.settings_theme_slot_inverse_on_surface),
                    ThemePaletteItem(ThemeColorSlot.SurfaceTint, R.string.settings_theme_slot_surface_tint),
                ),
            ),
        ),
    ),
    ThemePaletteGroup(
        title = R.string.settings_theme_group_error,
        bands = listOf(
            ThemePaletteBand(
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.Error, R.string.settings_theme_slot_error),
                    ThemePaletteItem(ThemeColorSlot.OnError, R.string.settings_theme_slot_on_error),
                    ThemePaletteItem(ThemeColorSlot.ErrorContainer, R.string.settings_theme_slot_error_container),
                    ThemePaletteItem(ThemeColorSlot.OnErrorContainer, R.string.settings_theme_slot_on_error_container),
                ),
            ),
        ),
    ),
    ThemePaletteGroup(
        title = R.string.settings_theme_group_outline,
        bands = listOf(
            ThemePaletteBand(
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.Outline, R.string.settings_theme_slot_outline),
                    ThemePaletteItem(ThemeColorSlot.OutlineVariant, R.string.settings_theme_slot_outline_variant),
                    ThemePaletteItem(ThemeColorSlot.Scrim, R.string.settings_theme_slot_scrim),
                ),
            ),
        ),
    ),
    ThemePaletteGroup(
        title = R.string.settings_theme_group_fixed,
        bands = listOf(
            ThemePaletteBand(
                title = R.string.settings_theme_band_primary_fixed,
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.PrimaryFixed, R.string.settings_theme_slot_primary_fixed),
                    ThemePaletteItem(ThemeColorSlot.OnPrimaryFixed, R.string.settings_theme_slot_on_primary_fixed),
                    ThemePaletteItem(ThemeColorSlot.PrimaryFixedDim, R.string.settings_theme_slot_primary_fixed_dim),
                    ThemePaletteItem(ThemeColorSlot.OnPrimaryFixedVariant, R.string.settings_theme_slot_on_primary_fixed_variant),
                ),
            ),
            ThemePaletteBand(
                title = R.string.settings_theme_band_secondary_fixed,
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.SecondaryFixed, R.string.settings_theme_slot_secondary_fixed),
                    ThemePaletteItem(ThemeColorSlot.OnSecondaryFixed, R.string.settings_theme_slot_on_secondary_fixed),
                    ThemePaletteItem(ThemeColorSlot.SecondaryFixedDim, R.string.settings_theme_slot_secondary_fixed_dim),
                    ThemePaletteItem(ThemeColorSlot.OnSecondaryFixedVariant, R.string.settings_theme_slot_on_secondary_fixed_variant),
                ),
            ),
            ThemePaletteBand(
                title = R.string.settings_theme_band_tertiary_fixed,
                colors = listOf(
                    ThemePaletteItem(ThemeColorSlot.TertiaryFixed, R.string.settings_theme_slot_tertiary_fixed),
                    ThemePaletteItem(ThemeColorSlot.OnTertiaryFixed, R.string.settings_theme_slot_on_tertiary_fixed),
                    ThemePaletteItem(ThemeColorSlot.TertiaryFixedDim, R.string.settings_theme_slot_tertiary_fixed_dim),
                    ThemePaletteItem(ThemeColorSlot.OnTertiaryFixedVariant, R.string.settings_theme_slot_on_tertiary_fixed_variant),
                ),
            ),
        ),
    ),
)

internal val themePaletteItemsBySlot =
    themePaletteGroups.flatMap { it.bands }.flatMap { it.colors }.associateBy { it.slot }
