package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.settings.R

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
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
    // 填充归 surface 收口（surfaceBright 纯色槽）
    val previewShape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(previewShape)
            .surface(solidStyle(SchemeColorSlot.SurfaceBright), previewShape),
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
    MineChatTheme {
        ThemePresetSection(themeId = "sakura", onThemeSelect = {})
    }
}
