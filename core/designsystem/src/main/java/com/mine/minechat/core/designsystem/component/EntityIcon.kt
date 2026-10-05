package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 实体图标（全项目列表行首统一分发器）：[Dimens.entityIconBase] 圆底盘 + [Dimens.entityIconSize] 图标，三级分发——
 *  1. [image] 非空且像图片引用 → 真实头像（Crop 圆形铺满底盘，助手列表）；
 *  2. [type] 非空且品牌 SVG 命中（[BrandIconResolver]）→ **透明底盘** + 等比 Fit 品牌 logo（提供商/模型，2026-09-18 用户拍板去圆盘底色）；
 *  3. 其余 → **透明底盘** + 名称首字符自然字号居中（预设/世界书/正则/知识库/工具等），字色 onSecondaryContainer。
 * [EntityCard] 的内置默认行首即本组件（以 title 作名称）；非 EntityCard 场景（如 [ModelCard]）直接调用。
 */
@Composable
fun EntityIcon(
    name: String,
    modifier: Modifier = Modifier,
    type: BrandIconType? = null,
    image: String? = null,
    baseSize: Dp = Dimens.entityIconBase,
    iconSize: Dp = Dimens.entityIconSize,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    // 只问"命中了没有"（命中即交给 BrandIcon 渲染，它自己再解析一次拿到文件名与着色方式）
    val brandType = remember(type, name) {
        type?.takeIf { t -> BrandIconResolver.resolve(context, t, name) != null }
    }

    Box(modifier = modifier.size(baseSize), contentAlignment = Alignment.Center) {
        when {
            image != null && image.looksLikeImageRef() -> AsyncImage(
                model = image,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape),
            )
            brandType != null -> BrandIcon(
                name = name,
                type = brandType,
                contentDescription = contentDescription,
                modifier = Modifier.size(iconSize),
            )
            // 兜底：透明底盘 + 首字符自然字号（去行高/字体 padding 让单字在行盒内真正居中）
            else -> Text(
                text = entityFallbackLetter(type, name),
                style = MaterialTheme.typography.titleMedium.copy(
                    lineHeight = TextUnit.Unspecified,
                    fontWeight = FontWeight.SemiBold,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/** 兜底首字符：品牌类别沿用 [BrandIconResolver.fallbackLetter]（模型剔 `/` 前缀），纯文字取名称首个字母/数字字符。 */
private fun entityFallbackLetter(type: BrandIconType?, name: String): String =
    if (type != null) {
        BrandIconResolver.fallbackLetter(type, name)
    } else {
        name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString().orEmpty()
    }

@Preview(showBackground = true)
@Composable
private fun EntityIconPreview() {
    MineChatTheme {
        Row(
            modifier = Modifier.padding(Dimens.spacingL),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EntityIcon(name = "默认预设")
            EntityIcon(name = "DeepSeek", type = BrandIconType.Provider)
            EntityIcon(name = "gpt-4o", type = BrandIconType.Model)
            EntityIcon(name = "无品牌匹配XYZ", type = BrandIconType.Provider)
        }
    }
}
