package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.LocalDarkMode
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/** 图标容器底色：语义化，具体颜色由派发器从主题取。 */
@Immutable
sealed interface EntityIconBackground {
    data object None : EntityIconBackground
    data object SurfaceBright : EntityIconBackground
    data class Custom(val color: Color) : EntityIconBackground
}

/**
 * 图标外观规格：尺寸 / 内容尺寸 / 形状 / 容器底色 / 首字样式。
 * 调用方只选语义，不直接画背景；背景与内容统一由 [EntityIcon] 渲染。
 */
@Immutable
data class EntityIconStyle(
    val size: Dp = Dimens.entityIconBase,
    val contentSize: Dp = Dimens.entityIconSize,
    val shape: Shape = CircleShape,
    val background: EntityIconBackground = EntityIconBackground.None,
    /** 首字兜底样式；null = 按 [size] 的 62% 自然字号（列表/品牌兜底默认）。 */
    val fallbackTextStyle: TextStyle? = null,
    /** 首字兜底颜色；null = onSecondaryContainer。 */
    val fallbackColor: Color? = null,
)

/** 行内图标配置：来源 + 外观。 */
@Immutable
data class EntityIconSpec(
    val name: String,
    val image: String? = null,
    val type: BrandIconType? = null,
    val style: EntityIconStyle = EntityIconStyle(),
)

/** 头像样式：SurfaceBright 圆底 + titleMedium 首字（原 AvatarCircle 语义）。 */
@Composable
fun entityAvatarStyle(size: Dp, shape: Shape = CircleShape): EntityIconStyle = EntityIconStyle(
    size = size,
    contentSize = size,
    shape = shape,
    background = EntityIconBackground.SurfaceBright,
    fallbackTextStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    fallbackColor = MaterialTheme.colorScheme.onSurface,
)

/**
 * 全局唯一实体图标派发器：图片 → 品牌 SVG → 首字兜底。
 *
 * 背景、尺寸、形状、着色全部由本件负责；调用方只用 [style] 表达语义，
 * 不再自己包 `Box.background` 或另选 AvatarCircle/BrandIcon。
 */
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
    val backgroundModifier = when (val background = style.background) {
        EntityIconBackground.None -> Modifier
        EntityIconBackground.SurfaceBright -> Modifier.background(MaterialTheme.colorScheme.surfaceBright)
        is EntityIconBackground.Custom -> Modifier.background(background.color)
    }

    Box(
        modifier = modifier
            .size(style.size)
            .clip(style.shape)
            .then(backgroundModifier),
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
                color = style.fallbackColor ?: MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun EntityIconPreview() {
    MineChatTheme {
        EntityIcon(name = "默认预设")
        EntityIcon(name = "DeepSeek", type = BrandIconType.Provider)
        EntityIcon(name = "gpt-4o", type = BrandIconType.Model)
        EntityIcon(name = "无品牌匹配XYZ", type = BrandIconType.Provider)
        EntityIcon(name = "A", style = entityAvatarStyle(40.dp))
    }
}
