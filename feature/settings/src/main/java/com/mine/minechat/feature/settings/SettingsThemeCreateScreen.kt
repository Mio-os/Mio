package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.LocalDarkMode
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.generateCustomThemeScheme
import com.mine.minechat.core.designsystem.theme.withBakedSchemes
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.newCustomThemeTemplate
import com.mine.minechat.feature.settings.R
import com.mine.minechat.feature.settings.component.SeedColorRow
import com.mine.minechat.feature.settings.component.ThemeColorPickerPanel
import com.mine.minechat.feature.settings.component.ThemePreview
import com.mine.minechat.feature.settings.component.ThemeSchemeSettings
import com.mine.minechat.feature.settings.component.ThemeVariantSelector
import org.koin.androidx.compose.koinViewModel

// 创建/编辑自定义主题页：按色数渲染种子色圈与取色器，顶栏调配色风格与方案，保存时烘焙明暗两套色板冻结
@Composable
fun SettingsThemeCreateScreen(
    themeId: String?,
    colorMode: ThemeColorMode,
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isEditing = themeId != null
    val editingTheme = uiState.customThemes.find { it.id == themeId }

    // 编辑模式：等主题从 DataStore 加载出来再建表单，避免首帧闪烁
    if (isEditing && editingTheme == null) {
        SettingsPage(
            title = stringResource(R.string.settings_theme_edit),
            onBack = onBack,
        ) {}
        return
    }

    val initialTheme = remember(editingTheme?.id) {
        editingTheme ?: newCustomThemeTemplate(colorMode)
    }

    SettingsThemeCreateScreenContent(
        isEditing = isEditing,
        initialTheme = initialTheme,
        onBack = onBack,
        onSave = { theme ->
            viewModel.onSaveCustomTheme(theme)
            onBack()
        },
    )
}

// 页面主体：持草稿状态与骨架，顶栏动作 / 草稿色板 / 种子取色区各为私有子件
@Composable
private fun SettingsThemeCreateScreenContent(
    isEditing: Boolean,
    initialTheme: CustomTheme,
    onBack: () -> Unit,
    onSave: (CustomTheme) -> Unit,
) {
    var currentTheme by remember(initialTheme.id) { mutableStateOf(initialTheme) }
    var selectedColorIndex by remember { mutableIntStateOf(0) }
    val draftScheme = rememberDraftScheme(currentTheme)

    SettingsPage(
        title = stringResource(
            if (isEditing) R.string.settings_theme_edit else R.string.settings_theme_create,
        ),
        onBack = onBack,
        topBarActions = {
            ThemeCreateTopBarActions(
                theme = currentTheme,
                onThemeChange = { currentTheme = it },
            )
        },
    ) {
        OutlinedTextField(
            value = currentTheme.name,
            onValueChange = { currentTheme = currentTheme.copy(name = it) },
            label = { Text(stringResource(R.string.settings_theme_name)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        ThemePreview(draftScheme)

        SeedColorPickerSection(
            seeds = currentTheme.seedColorsArgb,
            selectedIndex = selectedColorIndex,
            onSelectIndex = { selectedColorIndex = it },
            onSeedColorChange = { color ->
                val argb = color.toArgb().toLong() and 0xFFFFFFFFL
                currentTheme = currentTheme.copy(
                    seedColorsArgb = currentTheme.seedColorsArgb
                        .mapIndexed { index, seed -> if (index == selectedColorIndex) argb else seed },
                )
            },
        )

        Button(
            onClick = { onSave(currentTheme.withBakedSchemes()) },
            enabled = currentTheme.name.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.settings_theme_save))
        }
    }
}

// 草稿色板：预览用，随各参数实时生成（保存时另经 withBakedSchemes 冻结）
@Composable
private fun rememberDraftScheme(theme: CustomTheme): ColorScheme {
    val dark = LocalDarkMode.current
    return remember(
        theme.colorMode,
        theme.spec,
        theme.variant,
        theme.seedColorsArgb,
        theme.contrastLevel,
        dark,
    ) {
        generateCustomThemeScheme(
            theme.colorMode,
            theme.spec,
            theme.variant,
            theme.seedColorsArgb,
            theme.contrastLevel,
            dark,
        )
    }
}

// 顶栏动作：调色板（仅一色）选 Variant + 齿轮调规范与对比度
@Composable
private fun ThemeCreateTopBarActions(
    theme: CustomTheme,
    onThemeChange: (CustomTheme) -> Unit,
) {
    if (theme.colorMode == ThemeColorMode.One) {
        ThemeVariantSelector(
            variant = theme.variant,
            onVariantChange = { onThemeChange(theme.copy(variant = it)) },
        )
    }
    ThemeSchemeSettings(
        colorMode = theme.colorMode,
        spec = theme.spec,
        contrastLevel = theme.contrastLevel,
        onSpecChange = { onThemeChange(theme.copy(spec = it)) },
        onContrastChange = { onThemeChange(theme.copy(contrastLevel = it)) },
    )
}

// 种子取色区：种子色圈行（选圈）+ 取色面板（改当前圈颜色）
@Composable
private fun SeedColorPickerSection(
    seeds: List<Long>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    onSeedColorChange: (Color) -> Unit,
) {
    SeedColorRow(
        seeds = seeds,
        selectedIndex = selectedIndex,
        onSelect = onSelectIndex,
    )
    ThemeColorPickerPanel(
        key = selectedIndex,
        color = Color(
            seeds.getOrElse(selectedIndex) { CustomTheme.DefaultSeedPrimary }.toInt(),
        ),
        onColorChange = onSeedColorChange,
    )
}

@Preview(showBackground = true)
@Composable
private fun SettingsThemeCreateScreenPreview() {
    MineChatTheme {
        SettingsThemeCreateScreenContent(
            isEditing = false,
            initialTheme = newCustomThemeTemplate(ThemeColorMode.Three),
            onBack = {},
            onSave = {},
        )
    }
}
