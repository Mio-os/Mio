package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.rememberCustomFonts
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.settings.R
import java.io.File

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
        )
        // 填充归 surface 收口（surfaceBright 纯色槽）
        val previewShape = RoundedCornerShape(previewCorner)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(previewShape)
                .surface(solidStyle(SchemeColorSlot.SurfaceBright), previewShape)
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
                Text(
                    text = if (path.isBlank()) stringResource(R.string.settings_font_none) else File(path).name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = { Text(hint) },
            trailingContent = {
                if (path.isBlank()) {
                    FilledTonalButton(onClick = onPick) {
                        Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(addIconSize))
                        Spacer(Modifier.width(addLabelSpacing))
                        Text(stringResource(R.string.settings_font_add))
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onPick) {
                            Text(stringResource(R.string.settings_font_change))
                        }
                        IconButton(onClick = onClear) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = stringResource(R.string.settings_font_remove),
                                tint = MaterialTheme.colorScheme.error,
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
    MineChatTheme {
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
