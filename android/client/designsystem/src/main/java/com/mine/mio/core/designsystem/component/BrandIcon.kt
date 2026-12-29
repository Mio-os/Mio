package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.styleColors
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlin.math.roundToInt

// 品牌 logo 图标（纯图标渲染器，不带底盘）：按 name 匹配 assets/icons 的 SVG 渲染；
// 剪影稿按主题前景色着色、真彩稿原样固色（着色走绘制期 ColorFilter，不进 Coil 缓存键）；未匹配兜底裸首字母
@Composable
internal fun BrandIcon(
    name: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    type: BrandIconType = BrandIconType.Model,
) {
    val context = LocalContext.current
    // 跟随 Mio 自身颜色模式（App 内 Light/Dark/System），不能用系统 uiMode 判：
    // App 浅色 + 系统深色时，系统值会让 Kimi 选到白 K 的 dark 变体。
    val darkTheme = LocalDarkMode.current
    val asset = remember(type, name, darkTheme) { BrandIconResolver.resolve(context, type, name, darkTheme) }

    if (asset != null) {
        val model = remember(asset.fileName, context) {
            ImageRequest.Builder(context)
                .data("file:///android_asset/icons/${type.dir}/${asset.fileName}")
                .build()
        }
        // 剪影稿随主题：色取 onSurface（页面内容前景色）——底盘已去（归调用方，且计划完全删除），
        // 图标直接压在页面背景上，故不能再拿旧圆盘的 onSecondaryContainer。
        val tintColor = MaterialTheme.styleColors.colorScheme.onSurface
        val colorFilter = remember(asset.silhouette, tintColor) {
            if (asset.silhouette) ColorFilter.tint(tintColor, BlendMode.SrcIn) else null
        }
        AsyncImage(
            model = model,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            colorFilter = colorFilter,
            modifier = modifier,
        )
    } else {
        BoxWithConstraints(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = BrandIconResolver.fallbackLetter(type, name),
                // 字号随图标尺寸缩放：小圆里固定 16sp 的 titleMedium 会因字体上下留白不对称而明显偏位。
                // 取直径约 62% 作字号、去掉行高(24sp)与字体 padding，让单字母在行盒内真正居中。
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = with(LocalDensity.current) { (maxWidth * 0.62f).toSp() },
                    lineHeight = TextUnit.Unspecified,
                    fontWeight = FontWeight.SemiBold,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
                color = MaterialTheme.styleColors.colorScheme.onSecondaryContainer,
            )
        }
    }
}