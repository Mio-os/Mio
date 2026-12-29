package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.colorSwatchSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

// 图标容器底色：语义化，具体颜色由派发器从主题取
@Immutable
sealed interface EntityIconBackground {
    data object None : EntityIconBackground
    data object SurfaceBright : EntityIconBackground
    data class Custom(val color: Color) : EntityIconBackground
}

// 图标外观规格：尺寸 / 内容尺寸 / 形状（null 时动态遵循当前 StylePack.tokens.shapes.avatar） / 容器底色 / 首字样式；调用方只选语义
@Immutable
data class EntityIconStyle(
    val size: Dp = Dimens.entityIconBase,
    val contentSize: Dp = Dimens.entityIconSize,
    val shape: Shape? = null,
    val background: EntityIconBackground = EntityIconBackground.None,
    // 首字兜底样式；null = 按 size 的 62% 自然字号
    val fallbackTextStyle: TextStyle? = null,
    // 首字兜底颜色；null = onSecondaryContainer
    val fallbackColor: Color? = null,
)

// 行内图标配置：来源 + 外观
@Immutable
data class EntityIconSpec(
    val name: String,
    val image: String? = null,
    val type: BrandIconType? = null,
    val style: EntityIconStyle = EntityIconStyle(),
)

// 头像样式：SurfaceBright 底 + titleMedium 首字，默认形状动态遵循当前 StylePack.tokens.shapes.avatar
@Composable
fun entityAvatarStyle(
    size: Dp,
    shape: Shape = LocalMioStyleKit.current.tokens.shapes.avatar,
): EntityIconStyle = EntityIconStyle(
    size = size,
    contentSize = size,
    shape = shape,
    background = EntityIconBackground.SurfaceBright,
    fallbackTextStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    fallbackColor = MaterialTheme.styleColors.colorScheme.onSurface,
)

// 模板弹窗提供商图标规格：32dp 占位框内放 24dp 图标（留 4dp 呼吸边距）且不做圆形裁剪，避免贴边 SVG 被切角
fun providerBrandIconSpec(name: String): EntityIconSpec = EntityIconSpec(
    name = name,
    type = BrandIconType.Provider,
    style = EntityIconStyle(
        size = Dimens.entityOptionRowAvatarSize,
        contentSize = Dimens.entityIconSize,
        shape = RectangleShape,
        background = EntityIconBackground.None,
    ),
)

// 列表卡提供商图标名解析：优先按用户自定义名称匹配，未命中则回落到模板/协议默认图标键
@Composable
fun resolveProviderIconName(displayName: String, fallbackIconName: String): String {
    val context = LocalContext.current
    val darkTheme = LocalDarkMode.current
    return remember(displayName, fallbackIconName, darkTheme) {
        if (BrandIconResolver.resolve(context, BrandIconType.Provider, displayName, darkTheme) != null) {
            displayName
        } else {
            fallbackIconName
        }
    }
}

// 全局唯一实体图标派发器：图片 → 品牌 SVG → 首字兜底；
// 背景、尺寸、形状、着色全由本件负责，调用方只用 style 表达语义
@Composable
fun EntityIcon(
    name: String,
    modifier: Modifier = Modifier,
    image: String? = null,
    type: BrandIconType? = null,
    style: EntityIconStyle = EntityIconStyle(),
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    val darkTheme = LocalDarkMode.current
    val imageRef = image?.takeIf { it.looksLikeImageRef() }
    val brandType = remember(type, name, imageRef, darkTheme) {
        if (imageRef != null) {
            null
        } else {
            type?.takeIf { t -> BrandIconResolver.resolve(context, t, name, darkTheme) != null }
        }
    }
    val resolvedShape = style.shape ?: LocalMioStyleKit.current.tokens.shapes.avatar
    val surfaceStyle = when (val background = style.background) {
        EntityIconBackground.None -> null
        EntityIconBackground.SurfaceBright -> LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
        is EntityIconBackground.Custom -> colorSwatchSurface(background.color)
    }
    val surfaceModifier = if (surfaceStyle != null) {
        Modifier.surface(surfaceStyle, resolvedShape)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(style.size)
            .then(surfaceModifier)
            .clip(resolvedShape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            imageRef != null -> EntityImage(
                model = imageRef,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
            )
            brandType != null -> BrandIcon(
                name = name,
                type = brandType,
                contentDescription = contentDescription,
                modifier = Modifier.size(style.contentSize),
            )
            else -> Text(
                text = type?.let { BrandIconResolver.fallbackLetter(it, name) }
                    ?: name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString().orEmpty(),
                style = style.fallbackTextStyle ?: MaterialTheme.typography.titleMedium.copy(
                    fontSize = with(LocalDensity.current) { (style.size * 0.62f).toSp() },
                    lineHeight = TextUnit.Unspecified,
                    fontWeight = FontWeight.SemiBold,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
                color = style.fallbackColor ?: MaterialTheme.styleColors.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun EntityIconPreview() {
    MioTheme {
        EntityIcon(name = "默认预设")
        EntityIcon(name = "DeepSeek", type = BrandIconType.Provider)
        EntityIcon(name = "gpt-4o", type = BrandIconType.Model)
        EntityIcon(name = "无品牌匹配XYZ", type = BrandIconType.Provider)
        EntityIcon(name = "A", style = entityAvatarStyle(40.dp))
    }
}
