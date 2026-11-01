package com.mine.minechat.core.designsystem.component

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
import com.mine.minechat.core.designsystem.theme.LocalDarkMode
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlin.math.roundToInt

/**
 * 品牌 logo 图标（纯图标渲染器，自己永不带底盘；底盘归调用方——聊天按钮/消息头圆底/顶栏裸放）：
 * 按 [name]（提供商名 或 模型名/模型 id）在 [type] 对应的 assets/icons 子目录匹配成品 SVG，
 * 经 Coil + SvgDecoder 解码渲染。
 *
 * **先按主题选文件，再按文件内容决定着色**（[BrandIconResolver] 判一次并进程内缓存，见 [isSilhouetteSvg]）：
 *  - `name-on-light` / `name-on-dark` 变体存在 → 按 `LocalDarkMode.current` 选对应文件（变体优先，缺失回退 base）；
 *  - 剪影稿（只写 `currentColor`／黑白灰，即"颜色由外部给"）→ 取主题前景色 `onSurface` 着色：暗色主题下
 * 不会黑成一团；
 *  - 真彩稿（文件里写死了品牌色）→ 原样固色，一个像素都不涂改（涂改 = 品牌色不可逆丢失）。
 *  着色走绘制期 [ColorFilter]（SrcIn，按 alpha 铺色），**不进 Coil 缓存键** → 明暗两态共用同一份解码结果，零额外内存。
 *
 * 找不到匹配时兜底为裸首字母居中（onSecondaryContainer，字号随传入尺寸 62% 缩放；模型取剔除
 * `/` 前缀后真实名的首字符；用户拍板去 secondaryContainer 自带圆盘，与 EntityIcon 兜底形态对齐）。
 */
@Composable
internal fun BrandIcon(
    name: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    type: BrandIconType = BrandIconType.Model,
) {
    val context = LocalContext.current
    // 跟随 MineChat 自身颜色模式（App 内 Light/Dark/System），不能用系统 uiMode 判：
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
        val tintColor = MaterialTheme.colorScheme.onSurface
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
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}