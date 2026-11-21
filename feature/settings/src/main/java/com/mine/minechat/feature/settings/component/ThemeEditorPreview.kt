package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.SectionLabel
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.settings.R

private val SampleBorder = 1.dp

@Composable
internal fun ThemeEditorPreview(scheme: ColorScheme) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        SectionLabel(stringResource(R.string.settings_theme_preview_live))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(SampleBorder, scheme.outlineVariant),
            color = scheme.background,
            contentColor = scheme.onBackground,
        ) {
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

@Composable
private fun SampleText(label: Int, color: Color, contentColor: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, color = color, contentColor = contentColor, shape = MaterialTheme.shapes.medium) {
        Text(
            stringResource(label),
            modifier = Modifier.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ThemeEditorPreviewExample() {
    MineChatTheme { ThemeEditorPreview(MaterialTheme.colorScheme) }
}
