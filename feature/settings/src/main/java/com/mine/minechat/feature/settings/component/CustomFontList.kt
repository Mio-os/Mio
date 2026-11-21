package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.rememberCustomFonts
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.feature.settings.R
import java.io.File

private val sectionHintPadding = 32.dp
private val swatchSize = 48.dp
private val swatchCorner = 12.dp
private val swatchBorderWidth = 2.dp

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
                    Text(
                        text = group.name.ifEmpty { stringResource(R.string.settings_unnamed_font) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                supportingContent = {
                    Text(
                        text = groupSlotSummary(group),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    Row {
                        IconButton(onClick = { onEditClick(group.id) }) {
                            Icon(AppIcons.Settings_Edit, contentDescription = null)
                        }
                        IconButton(onClick = { onDeleteRequest(group) }) {
                            Icon(
                                AppIcons.Settings_Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
            )
        }
    }
}

// 自定义字体组的前置色块：渲染「Aa」合成字体预览，选中加描边
@Composable
private fun CustomFontSwatch(
    group: CustomFontGroup,
    selected: Boolean,
) {
    val fonts = rememberCustomFonts(group.latinPath, group.cjkPath)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(swatchSize)
            .clip(RoundedCornerShape(swatchCorner))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHighest,
            )
            .border(
                width = swatchBorderWidth,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape = RoundedCornerShape(swatchCorner),
            ),
    ) {
        Text(
            text = fonts.rememberText("Aa"),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.textColors.primary,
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
    MineChatTheme {
        CustomFontList(
            customFontGroups = listOf(CustomFontGroup(id = "example", name = "中英混排")),
            selectedFontGroupId = "example",
            onFontSelect = {},
            onEditClick = {},
            onDeleteRequest = {},
        )
    }
}
