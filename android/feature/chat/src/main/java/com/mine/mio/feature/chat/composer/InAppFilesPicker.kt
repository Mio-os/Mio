package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.mediaview.MediaImageThumbnail
import com.mine.mio.core.mediaview.rememberMediaImage
import org.koin.compose.koinInject
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.attachments.AttachmentFileIcon
import com.mine.mio.feature.chat.attachments.InAppFile
import com.mine.mio.feature.chat.attachments.attachmentFileSubtitle
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.component.MioButton

private val PickerEmptyPadV = 32.dp
private val PickerCheckBadgeSize = 22.dp


// 应用内附件选择器（胶囊第 4 项「应用内」的选取面）：
// 单一 LazyVerticalGrid——图片 = 3 列缩略图格，文件 = 整行（span 3）图标 + 名称；
// 点格切换选中（角标勾），底部「添加 (N)」确认后回调 onPicked（part 复用原文件路径，零拷贝）。

// 选择器私有尺寸（集中声明，ui-rules §3.7）
private val inAppPickerGridSpacing = 4.dp
private val inAppPickerHozPadding = 16.dp
private val inAppPickerSelectionIconSize = 20.dp
private val inAppPickerConfirmTopGap = 12.dp
private val inAppPickerMaxHeight = 420.dp

// 选中态键 = 落库 url（复用附件的唯一稳定身份）。
@Composable
internal fun InAppFilesPicker(
    files: List<InAppFile>,
    onConfirm: (List<ChatMessagePart>) -> Unit,
) {
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val images = remember(files) {
        val seen = HashMap<String, Int>()
        files.filter { it.isImage }.map { f ->
            val base = "img:${f.part.urlKey()}"
            val count = (seen[base] ?: 0) + 1
            seen[base] = count
            (if (count == 1) base else "$base#$count") to f
        }
    }
    val documents = remember(files) {
        val seen = HashMap<String, Int>()
        files.filter { !it.isImage }.map { f ->
            val base = "doc:${f.part.urlKey()}"
            val count = (seen[base] ?: 0) + 1
            seen[base] = count
            (if (count == 1) base else "$base#$count") to f
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = inAppPickerHozPadding),
    ) {
        if (files.isEmpty()) {
            Text(
                text = stringResource(R.string.chat_attach_inapp_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = PickerEmptyPadV),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(inAppPickerGridSpacing),
                verticalArrangement = Arrangement.spacedBy(inAppPickerGridSpacing),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(inAppPickerMaxHeight),
            ) {
                if (images.isNotEmpty()) {
                    item(key = "header:images", span = { GridItemSpan(3) }, contentType = "header") { SectionHeader(stringResource(R.string.chat_attach_inapp_images)) }
                    items(images.size, key = { i -> images[i].first }, contentType = { "image" }) { i ->
                        val f = images[i].second
                        ImageCell(f, selected[f.part.urlKey()] == true) {
                            toggleAttachmentSelection(selected, f.part.urlKey())
                        }
                    }
                }
                if (documents.isNotEmpty()) {
                    item(key = "header:documents", span = { GridItemSpan(3) }, contentType = "header") { SectionHeader(stringResource(R.string.chat_attach_inapp_documents)) }
                    items(documents.size, key = { i -> documents[i].first }, contentType = { "document" }) { i ->
                        val f = documents[i].second
                        DocumentRow(f, selected[f.part.urlKey()] == true) {
                            toggleAttachmentSelection(selected, f.part.urlKey())
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(inAppPickerConfirmTopGap))
        MioButton(
            onClick = {
                val picked = files.filter { selected[it.part.urlKey()] == true }.map { it.part }
                if (picked.isNotEmpty()) onConfirm(picked)
            },
            enabled = selected.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.chat_attach_inapp_confirm, selected.size))
        }
        Spacer(Modifier.navigationBarsPadding().height(MaterialTheme.mioSpacing.m))
    }
}

// 落库 url 唯一键：Image 与 Document 都以 url 为身份。
private fun ChatMessagePart.urlKey(): String = when (this) {
    is ChatMessagePart.Image -> url
    is ChatMessagePart.Document -> url
    else -> ""
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(vertical = MaterialTheme.mioSpacing.s),
    )
}

// 图片格：缩略图 + 右上角选中勾（选中 = 主色圆形底 + 对勾图标）。
@Composable
private fun ImageCell(file: InAppFile, isSelected: Boolean, onToggle: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clickable(onClick = onToggle),
    ) {
        val part = file.part as ChatMessagePart.Image
        val image = rememberMediaImage(koinInject<MioApi>().media.library, part.url)
        MediaImageThumbnail(image.source, image.info?.title, Modifier.fillMaxSize(),
            isolated = image.info?.hasCloudObject == true, scale = ContentScale.Crop)
        if (isSelected) {
            val engine = LocalSurfaceEngine.current
            val badgeShape = MaterialTheme.mioShapes.pill
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(MaterialTheme.mioSpacing.sm)
                    .size(PickerCheckBadgeSize)
                    .surface(engine.surface(SurfaceSlot.Badge, null), badgeShape),
            ) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                    contentDescription = null,
                    tint = engine.badgeContentColor(),
                    modifier = Modifier.padding(MaterialTheme.mioSpacing.xs),
                )
            }
        }
    }
}

// 文件行：图标 + 名称 + 右侧选中勾。
@Composable
private fun DocumentRow(file: InAppFile, isSelected: Boolean, onToggle: () -> Unit) {
    EntityCard(
        title = file.name,
        subtitle = attachmentFileSubtitle(file.name, file.sizeBytes),
        onClick = onToggle,
        leading = { AttachmentFileIcon() },
        trailing = {
            Box(Modifier.size(inAppPickerSelectionIconSize)) {
                if (isSelected) Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                    contentDescription = null,
                    tint = MaterialTheme.styleColors.colorScheme.primary,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
    )
}

// Map 只保存已选身份：取消即删除，数量、按钮可用性与实际提交共用同一集合。
internal fun toggleAttachmentSelection(selected: MutableMap<String, Boolean>, key: String) {
    if (selected.containsKey(key)) selected.remove(key) else selected[key] = true
}
