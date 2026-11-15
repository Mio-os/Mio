package com.mine.minechat.feature.chat.message.parts

import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.feature.chat.LruMap
import java.io.File

// 消息内附件渲染尺寸（私有，仅本文件用）
private val AttachmentImageMaxWidthFraction = 0.72f
private val AttachmentImageCorner = 16.dp
private val AttachmentFileIconSize = 20.dp
private val AttachmentFileCorner = 12.dp

// 图片宽高比探针缓存（路径 → aspect，主线程 LruMap）：尺寸预定——本地文件只解 bounds（亚毫秒、每路径一次）
// 先占住最终高，解码落地无缝换图；探不到不缓存
private val ImageAspectCache = LruMap<String, Float>(64)

private fun imageAspectRatio(file: File): Float? {
    ImageAspectCache[file.absolutePath]?.let { return it }
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, opts)
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
    val aspect = opts.outWidth.toFloat() / opts.outHeight
    ImageAspectCache[file.absolutePath] = aspect
    return aspect
}

// 消息气泡里的图片附件：随宽度等比铺开、圆角裁切（用户消息靠右、助手靠左对齐）
@Composable
internal fun ImageAttachment(url: String, modifier: Modifier = Modifier, widthScale: Float = 1f) {
    if (url.startsWith(com.mine.minechat.core.domain.repository.MediaReferencePrefix)) {
        CloudImageAttachment(url, modifier)
        return
    }
    // ⚠ 经 localPathOf 解码：落库 url 是百分号转义形态，裸剥前缀 ⇒ 气泡图裂图
    val file = File(AttachmentPaths.localPathOf(url) ?: url)
    // 尺寸预定（r2）：首帧布局即最终高度；探不到退回原行为（零高 → 解码落地长出）
    val aspect = remember(file) { imageAspectRatio(file) }
    Column(modifier) {
        AsyncImage(
            model = file,
            contentDescription = null,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth(AttachmentImageMaxWidthFraction * widthScale)
                .then(if (aspect != null) Modifier.aspectRatio(aspect) else Modifier)
                .clip(RoundedCornerShape(AttachmentImageCorner)),
        )
        if (aspect != null) ImageBase64Export(file.nameWithoutExtension) { target ->
            file.inputStream().use { source ->
                com.mine.minechat.core.domain.attachment.writeMediaBase64(source, target)
            }
        }
    }
}

// 消息气泡里的文件附件：图标 + 文件名的小卡片（仅占位非交互）
// 表面随「显示消息气泡」门（LocalMessageSurfaceVisible）：关 = 与气泡一致地裸浮
@Composable
internal fun DocumentAttachment(fileName: String, modifier: Modifier = Modifier) {
    val visible = LocalMessageSurfaceVisible.current
    // 填充归 surface 收口：门开 = surfaceContainerHigh 纯色槽，门关 = 裸浮
    val fileShape = RoundedCornerShape(AttachmentFileCorner)
    Surface(
        shape = fileShape,
        color = Color.Transparent,
        modifier = modifier.then(
            if (visible) Modifier.surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), fileShape) else Modifier,
        ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Icon(
                imageVector = AppIcons.Composer_File,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(AttachmentFileIconSize),
            )
            Text(
                text = fileName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AttachmentContentPreview() {
    MineChatTheme {
        DocumentAttachment("年度总结.docx")
    }
}