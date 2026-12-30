package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.rememberCustomFonts
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R
import java.io.File
import com.mine.mio.core.designsystem.component.MioTonalButton
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot

private val previewSectionSpacing = 8.dp
private val previewCorner = 16.dp
private val previewPadding = 16.dp
private val previewLineSpacing = 4.dp
private val addIconSize = 18.dp
private val addLabelSpacing = 4.dp

// 实时预览英文槽+中文槽合成的字体
@Composable
internal fun FontPreview(latinPath: String, cjkPath: String) {
    val fonts = rememberCustomFonts(latinPath, cjkPath)

    Column(verticalArrangement = Arrangement.spacedBy(previewSectionSpacing)) {
        Text(
            text = stringResource(R.string.settings_theme_preview),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.styleColors.colorScheme.primary,
        )
        // 填充归 surface 收口（surfaceBright 纯色槽）
        val previewShape = com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes.shapeFor(previewCorner)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), previewShape)
                .clip(previewShape)
                .padding(previewPadding),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(previewLineSpacing)) {
                Text(
                    text = fonts.rememberText("你好,Mine 世界"),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = fonts.rememberText("The quick brown fox 123"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.secondary,
                )
            }
        }
    }
}

// 单个字体槽分区：标题 + 未选择时的「添加」/ 已选择时的文件名 + 更换 + 移除
@Composable
internal fun FontSlotGroup(
    title: String,
    path: String,
    hint: String,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    CardGroup(title = { Text(title) }) {
        item(
            headlineContent = {
                ScrollableSingleLineText(
                    text = if (path.isBlank()) stringResource(R.string.settings_font_none) else File(path).name,
                )
            },
            supportingContent = { Text(hint) },
            trailingContent = {
                val iconPack = LocalMioIconPack.current
                if (path.isBlank()) {
                    MioTonalButton(onClick = onPick) {
                        Icon(
                            iconPack.resolve(MioIconKey.Add),
                            contentDescription = null,
                            modifier = Modifier.size(addIconSize),
                        )
                        Spacer(Modifier.width(addLabelSpacing))
                        Text(stringResource(R.string.settings_font_add))
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MioTextButton(onClick = onPick) {
                            Text(stringResource(R.string.settings_font_change))
                        }
                        MioIconButton(onClick = onClear) {
                            Icon(
                                imageVector = iconPack.resolve(MioIconKey.Close),
                                contentDescription = stringResource(R.string.settings_font_remove),
                                tint = MaterialTheme.styleColors.colorScheme.error,
                            )
                        }
                    }
                }
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun FontGroupEditorFieldsPreview() {
    MioTheme {
        Column {
            FontPreview(latinPath = "", cjkPath = "")
            FontSlotGroup(
                title = stringResource(R.string.settings_font_latin),
                path = "",
                hint = stringResource(R.string.settings_font_latin_hint),
                onPick = {},
                onClear = {},
            )
        }
    }
}
