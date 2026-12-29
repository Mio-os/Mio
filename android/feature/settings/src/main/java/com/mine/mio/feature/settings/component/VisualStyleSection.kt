package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.StyleTuningPanel
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.feature.settings.R
import kotlinx.coroutines.flow.MutableStateFlow

// UI 风格选择区：遍历 StylePackRegistry.allVisible() 渲染 2 列自持缩略预览卡，
// 并在其下接入声明式 StyleTuningPanel（空 schema 时严格零渲染，无旧材质大类切换）。
@Composable
internal fun VisualStyleSection(
    styleKitId: String,
    styleTuningByStyleKit: Map<String, Map<String, StyleTuningValue>> = emptyMap(),
    themeSettings: ThemeSettings = ThemeSettings(),
    onStyleKitSelect: (String) -> Unit,
    onUpdateStyleTuning: (String, StyleTuningValue) -> Unit = { _, _ -> },
    onResetStyleTuning: () -> Unit = {},
    colorCatalog: ColorCatalogFacade? = null,
    devStylePackController: DevStylePackController? = null,
) {
    val registryRevision by StylePackRegistry.revision.collectAsStateWithLifecycle()
    val devController = rememberSettingsDevController(devStylePackController)
    val catalog = rememberSettingsColorCatalog(colorCatalog)
    val previewEnabledFlow = remember { MutableStateFlow(false) }
    val debugPacksEnabled by (devController?.enabled ?: previewEnabledFlow).collectAsStateWithLifecycle()
    val usePreviewOnly = LocalInspectionMode.current && !StyleSystemBootstrap.isInitialized
    val previewKit = LocalMioStyleKit.current
    val context = LocalContext.current
    val isDark = LocalDarkMode.current
    val previewBaseInput = remember(catalog, context, themeSettings, isDark, usePreviewOnly) {
        if (usePreviewOnly) {
            null
        } else {
            catalog?.resolveBaseColorInput(context, themeSettings, isDark)
        }
    }
    val activePack = remember(styleKitId, registryRevision, usePreviewOnly, previewKit) {
        if (usePreviewOnly) previewKit else StylePackRegistry.resolve(styleKitId)
    }
    val visiblePackRows = remember(registryRevision, debugPacksEnabled, usePreviewOnly, previewKit) {
        val packs = if (usePreviewOnly) listOf(previewKit) else StylePackRegistry.allVisible(includeDebug = debugPacksEnabled)
        packs.chunked(2)
    }
    val activeTuning = styleTuningByStyleKit[activePack.id].orEmpty()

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

        visiblePackRows.forEach { rowPacks ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                rowPacks.forEach { pack ->
                    StyleKitWireframeCard(
                        pack = pack,
                        selected = pack.id == activePack.id,
                        onClick = { onStyleKitSelect(pack.id) },
                        modifier = Modifier.weight(1f),
                        baseColorInput = previewBaseInput,
                    )
                }
                if (rowPacks.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        StyleTuningPanel(
            schema = activePack.tuningSchema,
            values = activeTuning,
            onValueChange = onUpdateStyleTuning,
            onReset = onResetStyleTuning,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun VisualStyleSectionPreview() {
    MioTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            VisualStyleSection(
                styleKitId = EffectSettings.DEFAULT_STYLE_KIT_ID,
                onStyleKitSelect = {},
            )
        }
    }
}
