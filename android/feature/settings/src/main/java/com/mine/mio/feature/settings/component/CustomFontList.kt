package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.rememberCustomFonts
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.feature.settings.R
import java.io.File

private val sectionHintPadding = 32.dp
private val swatchSize = 48.dp
private val swatchCorner = 12.dp

// 自定义字体列表：空则灰提示，否则每组一张 CardGroup 行
@Composable
internal fun CustomFontList(
    customFontGroups: List<CustomFontGroup>,
    selectedFontGroupId: String,
    onFontSelect: (String) -> Unit,
    onEditClick: (String) -> Unit,
    onDeleteRequest: (CustomFontGroup) -> Unit,
) {
    if (customFontGroups.isEmpty()) {
        // 页内区块 in-flow 空态提示：公共 EmptyStateHint + 外边距
        EmptyStateHint(
            text = stringResource(R.string.settings_no_custom_fonts),
            modifier = Modifier.padding(sectionHintPadding),
        )
        return
    }
    customFontGroups.forEach { group ->
        CardGroup {
            item(
                onClick = { onFontSelect(group.id) },
                leadingContent = {
                    CustomFontSwatch(
                        group = group,
                        selected = selectedFontGroupId == group.id,
                    )
                },
                headlineContent = {
                    ScrollableSingleLineText(
                        text = group.name.ifEmpty { stringResource(R.string.settings_unnamed_font) },
                    )
                },
                supportingContent = {
                    ScrollableSingleLineText(
                        text = groupSlotSummary(group),
                    )
                },
                trailingContent = {
                    val iconPack = LocalMioIconPack.current
                    Row {
                        MioIconButton(onClick = { onEditClick(group.id) }) {
                            Icon(
                                iconPack.resolve(MioIconKey.SettingsEdit),
                                contentDescription = stringResource(R.string.settings_font_edit),
                            )
                        }
                        MioIconButton(onClick = { onDeleteRequest(group) }) {
                            Icon(
                                iconPack.resolve(MioIconKey.Delete),
                                contentDescription = stringResource(R.string.settings_font_delete_title),
                                tint = MaterialTheme.styleColors.colorScheme.error,
                            )
                        }
                    }
                },
            )
        }
    }
}

// 自定义字体组的前置色块：渲染「Aa」合成字体预览，选中走 CardSelected 槽
@Composable
private fun CustomFontSwatch(
    group: CustomFontGroup,
    selected: Boolean,
) {
    val fonts = rememberCustomFonts(group.latinPath, group.cjkPath)
    val swatchShape = MaterialTheme.mioShapes.shapeFor(swatchCorner)
    val engine = LocalSurfaceEngine.current
    val surfaceSlot = if (selected) SurfaceSlot.CardSelected else SurfaceSlot.ControlInset
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(swatchSize)
            .surface(engine.surface(surfaceSlot, null), swatchShape)
            .clip(swatchShape),
    ) {
        Text(
            text = fonts.rememberText("Aa"),
            style = MaterialTheme.typography.titleMedium,
            color = if (selected) {
                LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()
            } else {
                MaterialTheme.textColors.primary
            },
        )
    }
}

// 自定义字体组的槽位摘要：英文 / 中文各显示文件名
private fun groupSlotSummary(group: CustomFontGroup): String {
    val parts = buildList {
        if (group.latinPath.isNotBlank()) add(File(group.latinPath).name)
        if (group.cjkPath.isNotBlank()) add(File(group.cjkPath).name)
    }
    return if (parts.isEmpty()) "" else parts.joinToString(" · ")
}

@Preview(showBackground = true)
@Composable
private fun CustomFontListPreview() {
    MioTheme {
        CustomFontList(
            customFontGroups = listOf(CustomFontGroup(id = "example", name = "中英混排")),
            selectedFontGroupId = "example",
            onFontSelect = {},
            onEditClick = {},
            onDeleteRequest = {},
        )
    }
}
