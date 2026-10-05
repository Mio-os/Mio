package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.extendColors

/** 徽章语义类型：决定 [Tag] 的底色 / 文字色（对齐 MR 的 TagType）。 */
enum class TagType { DEFAULT, SUCCESS, ERROR, WARNING, INFO }

/** 标签大小档：SMALL = 固定小标签（32×12 / 8sp）；LARGE = 固定类型标签（40×15 / 10sp）；
 *  META = 模型行放宽档（宽自适应 × 高内容撑 / 11sp / 胶囊，[ModelMetaTags] 专用）。 */
enum class TagSize { SMALL, LARGE, META }

// 标签字号（私有集中，随 [TagSize] 选档；lineHeight 对齐对应档位的高度）
private val tagSmallFontSize = 8.sp
private val tagSmallLineHeight = 12.sp
private val tagLargeFontSize = 10.sp
private val tagLargeLineHeight = 15.sp
// META 档对齐 MR labelSmall（11sp / 行高 16sp）：标签高 = 行高 + 竖内衬 1×2 = 18dp 内容撑出，不写死
private val tagMetaFontSize = 11.sp
private val tagMetaLineHeight = 16.sp

/**
 * 语义色徽章（对标 MR `ui/components/ui/Tag`）：圆角胶囊 + 一行小字，标注模型类型 / 能力 / 状态等。
 * 三档尺寸 [TagSize]：SMALL（[Dimens.tagWidth]×[Dimens.tagHeight] + 8sp，模态/能力）/
 * LARGE（[Dimens.tagLargeWidth]×[Dimens.tagLargeHeight] + 10sp，类型）/
 * META（宽自适应 × 高内容撑 = 行高 16sp + 竖内衬 1×2 + 11sp，模型行标签）。五档语义色走 [MaterialTheme.extendColors]。
 */
@Composable
fun Tag(
    modifier: Modifier = Modifier,
    type: TagType = TagType.DEFAULT,
    size: TagSize = TagSize.SMALL,
    onClick: (() -> Unit)? = null,
    children: @Composable RowScope.() -> Unit,
) {
    val background = when (type) {
        TagType.SUCCESS -> MaterialTheme.extendColors.green2
        TagType.ERROR -> MaterialTheme.extendColors.red2
        TagType.WARNING -> MaterialTheme.extendColors.orange2
        TagType.INFO -> MaterialTheme.extendColors.blue2
        else -> MaterialTheme.colorScheme.tertiaryContainer
    }
    val textColor = when (type) {
        TagType.SUCCESS -> MaterialTheme.extendColors.gray8
        TagType.ERROR -> MaterialTheme.extendColors.red8
        TagType.WARNING -> MaterialTheme.extendColors.orange8
        TagType.INFO -> MaterialTheme.extendColors.blue8
        else -> MaterialTheme.colorScheme.onTertiaryContainer
    }
    val large = size == TagSize.LARGE
    val (fontSize, lineHeight) = when (size) {
        TagSize.META -> tagMetaFontSize to tagMetaLineHeight
        TagSize.LARGE -> tagLargeFontSize to tagLargeLineHeight
        TagSize.SMALL -> tagSmallFontSize to tagSmallLineHeight
    }
    ProvideTextStyle(
        MaterialTheme.typography.labelSmall.copy(
            fontSize = fontSize,
            lineHeight = lineHeight,
            letterSpacing = 0.sp,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            color = textColor,
        )
    ) {
        Row(
            modifier = modifier
                .then(
                    if (size == TagSize.META) {
                        // 模型行放宽档：宽自适应（内容 + 6×2 内衬），高内容撑（行高 16sp + 竖 1×2，对拍 MR Tag 撑法规则），胶囊
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(background)
                            .padding(
                                horizontal = Dimens.tagMetaPaddingH,
                                vertical = Dimens.tagMetaPaddingV,
                            )
                    } else {
                        Modifier
                            .size(
                                width = if (large) Dimens.tagLargeWidth else Dimens.tagWidth,
                                height = if (large) Dimens.tagLargeHeight else Dimens.tagHeight,
                            )
                            .clip(RoundedCornerShape(if (large) Dimens.tagLargeCorner else Dimens.tagCorner))
                            .background(background)
                    },
                )
                .let { if (onClick != null) it.clickable { onClick() } else it },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            children()
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TagPreview() {
    MineChatTheme {
        Row(
            modifier = Modifier.padding(Dimens.spacingM),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tag(type = TagType.DEFAULT) { Text("默认") }
            Tag(type = TagType.SUCCESS) { Text("成功") }
            Tag(type = TagType.ERROR) { Text("错误") }
            Tag(type = TagType.WARNING) { Text("警告") }
            Tag(type = TagType.INFO) { Text("信息") }
            Tag(type = TagType.INFO, size = TagSize.LARGE) { Text("Chat") }
            Tag(type = TagType.SUCCESS, size = TagSize.META) { Text("Vision") }
            Tag(type = TagType.WARNING, size = TagSize.META) { Text("Tools") }
        }
    }
}