package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.SectionLabel
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.colorSwatchSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.settings.R

private val SampleBorder = 1.dp

@Composable
internal fun ThemeEditorPreview(scheme: ColorScheme) {
    val containerShape = MaterialTheme.mioShapes.container
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        SectionLabel(stringResource(R.string.settings_theme_preview_live))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("theme_editor_live_preview")
                .surface(
                    colorSwatchSurface(
                        color = scheme.background,
                        borderColor = scheme.outlineVariant,
                        borderWidth = SampleBorder,
                    ),
                    containerShape,
                ),
        ) {
            CompositionLocalProvider(LocalContentColor provides scheme.onBackground) {
                Column(Modifier.padding(Dimens.spacingM), verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    SampleText(
                        R.string.settings_theme_preview_question,
                        scheme.primaryContainer,
                        scheme.onPrimaryContainer,
                        Modifier.align(Alignment.End),
                    )
                    SampleText(R.string.settings_theme_preview_answer, scheme.surfaceContainerHigh, scheme.onSurface)
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        SampleText(R.string.settings_theme_preview_action, scheme.primary, scheme.onPrimary)
                        SampleText(R.string.settings_theme_preview_label, scheme.secondaryContainer, scheme.onSecondaryContainer)
                    }
                }
            }
        }
    }
}

@Composable
private fun SampleText(label: Int, color: Color, contentColor: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.surface(colorSwatchSurface(color), MaterialTheme.mioShapes.control),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Text(
                stringResource(label),
                modifier = Modifier.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ThemeEditorPreviewExample() {
    MioTheme { ThemeEditorPreview(MaterialTheme.styleColors.colorScheme) }
}
