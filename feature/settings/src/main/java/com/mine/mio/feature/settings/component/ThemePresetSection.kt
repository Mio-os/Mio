package com.mine.mio.feature.settings.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.style.surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.mioShapes
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot

// 预设主题区块：小标题 + 圆角容器内的主题按钮网格
@Composable
internal fun ThemePresetSection(
    themeId: String,
    onThemeSelect: (String) -> Unit,
) {
    Text(
        text = stringResource(R.string.settings_preset_theme),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.textColors.link,
        modifier = Modifier.padding(start = MaterialTheme.mioSpacing.xs, bottom = MaterialTheme.mioSpacing.s),
    )
    // 填充归 surface 收口（surfaceBright 纯色槽）
    val previewShape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.groupOuterCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), previewShape)
            .clip(previewShape),
    ) {
        PresetThemeButtonGroup(
            themeId = themeId,
            modifier = Modifier.fillMaxWidth(),
            onChangeTheme = onThemeSelect,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ThemePresetSectionPreview() {
    MioTheme {
        ThemePresetSection(themeId = "sakura", onThemeSelect = {})
    }
}
