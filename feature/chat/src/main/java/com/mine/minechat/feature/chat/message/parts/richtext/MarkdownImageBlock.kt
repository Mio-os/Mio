package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import com.mine.minechat.core.designsystem.component.ShimmerBox
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.feature.chat.message.LocalAsyncHeightLanded
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface
import dev.chrisbanes.haze.HazeState

// 图片块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
// 内衬略小于代码块（12/10），让外框底色露一圈「相框」边
private val ImageBlockInnerPadding = 8.dp
// 加载中/失败占位定高：图没回来前本征尺寸未知，不定高外框会塌成「边框+内衬」的扁条
private val ImageBlockPlaceholderHeight = 160.dp
// 失败态图标尺寸
private val ImageBlockErrorIconSize = 40.dp

/**
 * Markdown 图片块：外框与 [MarkdownCodeBlock] 完全一致（表面风格槽 imageBlock + shapes.large 圆角，
 * 玻璃/纯色质感两族由 Modifier.surface 收口），仅内部把代码换成一张 Coil 加载的图片。
 * 图片随气泡宽度等比铺开（ContentScale.FillWidth），四周留一圈底色内衬形成「相框」观感。
 * 加载中 = 定高 [ShimmerBox] 微光占位（行业骨架屏样式），失败 = 居中图片图标占位——
 * 两者都不再让外框塌成扁条（旧版无占位，painter 本征尺寸未知时高度为 0）。
 * 点击整框 → [ImagePreviewDialog] 全屏放大预览 + 底部下载按钮。
 * ④ B批拆包：Coil 异步图像本体（含微光占位/失败占位）拆 [ImageBlockAsyncImage]；相框玻璃外壳 + 点击预览留守。
 */
@Composable
internal fun MarkdownImageBlock(
    src: String,
    modifier: Modifier = Modifier,
    blur: Boolean = false,
    hazeState: HazeState? = null,
) {
    // 图片真正解码落地（占位 160dp → 按比例长高）——列表层据此补一次贴底（批 3a）
    val onLanded = LocalAsyncHeightLanded.current
    val contour = MaterialTheme.shapes.large
    // 全屏预览开关（组合期瞬时态：滚出销毁即复位，重进重新点开）
    var previewVisible by remember(src) { mutableStateOf(false) }
    // 经「显示消息气泡」门：关 = 相框消失、图片裸贴背景（用户拍板：正是想要的效果）
    val style = surfaceStylePack(blur && hazeState != null).imageBlock.respectMessageSurface()
    Box(
        modifier = modifier
            .surface(style, contour, hazeState)
            // 点击整框进全屏预览（clickable 在 surface 之后，涟漪随相框圆角裁切）
            .clickable { previewVisible = true },
        contentAlignment = Alignment.Center,
    ) {
        ImageBlockAsyncImage(src = src, onLanded = onLanded)
    }
    if (previewVisible) {
        ImagePreviewDialog(src = src, onDismiss = { previewVisible = false })
    }
}

/** Coil 异步图像本体：等比铺开 + 内衬「相框」；加载中 = 定高微光占位、失败 = 居中图标占位。④ B批拆包自 [MarkdownImageBlock]。 */
@Composable
private fun ImageBlockAsyncImage(src: String, onLanded: () -> Unit) {
    SubcomposeAsyncImage(
        model = src,
        contentDescription = null,
        contentScale = ContentScale.FillWidth,
        onSuccess = { onLanded() },
        modifier = Modifier
            .fillMaxWidth()
            .padding(ImageBlockInnerPadding),
        loading = {
            ShimmerBox(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ImageBlockPlaceholderHeight),
            )
        },
        error = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ImageBlockPlaceholderHeight),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Composer_Image,
                    contentDescription = stringResource(R.string.chat_image_load_failed),
                    modifier = Modifier.size(ImageBlockErrorIconSize),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun MarkdownImageBlockPreview() {
    MineChatTheme {
        MarkdownImageBlock(
            src = "https://storage.moegirl.org.cn/moegirl/commons/2/22/Moegirlpedia-logo.png",
        )
    }
}
