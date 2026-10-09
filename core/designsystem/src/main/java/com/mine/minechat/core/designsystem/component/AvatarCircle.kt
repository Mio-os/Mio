package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 圆形头像：surfaceBright 实心圆 + 首字符占位（助手列表 / 侧边栏切换器 / 详情页共用）。
 * [image] 非空且像图片引用（绝对路径 / URL）时优先渲染图片（Crop 圆形裁剪），否则回落 [text]；
 * 图片分支走 [EntityImage]（**固定解码尺寸 + 进程内同步缓存**：共享元素转场两端同键、目标端首帧即有图）。
 * 轮廓形状经 [shape] 注入（默认圆形）：生成中「头像涌动」的花边旋转形状由调用方传入，
 * 见 chat/message/rememberAvatarSurgeShape。
 */
@Composable
fun AvatarCircle(
    text: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    image: String? = null,
    shape: Shape = CircleShape,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceBright),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null && image.looksLikeImageRef()) {
            // 走 EntityImage（固定解码尺寸 + 进程内同步缓存）：转场两端同键、目标端首帧即有图，见其 KDoc
            EntityImage(
                model = image,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 头像图片引用判定：绝对路径（相册复制到私有目录）或 http(s)/file URL；遗留的单字符头像值不命中、回落字符。（EntityIcon 复用 → internal） */
internal fun String.looksLikeImageRef(): Boolean =
    startsWith("/") || startsWith("http://") || startsWith("https://") || startsWith("file:")

@Preview(showBackground = true)
@Composable
private fun AvatarCirclePreview() {
    MineChatTheme {
        AvatarCircle(text = "A")
    }
}