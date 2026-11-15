package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.attachments.InAppFile
import java.io.File

// 应用内附件选择器（胶囊第 4 项「应用内」的选取面）：
// 单一 LazyVerticalGrid——图片 = 3 列缩略图格，文件 = 整行（span 3）图标 + 名称；
// 点格切换选中（角标勾），底部「添加 (N)」确认后回调 onPicked（part 复用原文件路径，零拷贝）。

// 选择器私有尺寸（集中声明，ui-rules §3.7）
private val inAppPickerThumbSize = 96.dp
private val inAppPickerGridSpacing = 2.dp
private val inAppPickerHozPadding = 16.dp
private val inAppPickerFileIconSize = 20.dp
private val inAppPickerConfirmTopGap = 12.dp
private val inAppPickerMaxHeight = 420.dp

// 选中态键 = 落库 url（复用附件的唯一稳定身份）。
@Composable
internal fun InAppFilesPicker(
    files: List<InAppFile>,
    onConfirm: (List<ChatMessagePart>) -> Unit,
) {
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val images = files.filter { it.isImage }
    val documents = files.filter { !it.isImage }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = inAppPickerHozPadding),
    ) {
        if (files.isEmpty()) {
            Text(
                text = stringResource(R.string.chat_attach_inapp_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 32.dp),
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
                    item(span = { GridItemSpan(3) }) { SectionHeader(stringResource(R.string.chat_attach_inapp_images)) }
                    items(images.size) { i ->
                        val f = images[i]
                        ImageCell(f, selected[f.part.urlKey()] == true) {
                            toggleAttachmentSelection(selected, f.part.urlKey())
                        }
                    }
                }
                if (documents.isNotEmpty()) {
                    item(span = { GridItemSpan(3) }) { SectionHeader(stringResource(R.string.chat_attach_inapp_documents)) }
                    items(documents.size) { i ->
                        val f = documents[i]
                        DocumentRow(f, selected[f.part.urlKey()] == true) {
                            toggleAttachmentSelection(selected, f.part.urlKey())
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(inAppPickerConfirmTopGap))
        Button(
            onClick = {
                val picked = files.filter { selected[it.part.urlKey()] == true }.map { it.part }
                if (picked.isNotEmpty()) onConfirm(picked)
            },
            enabled = selected.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.chat_attach_inapp_confirm, selected.size))
        }
        Spacer(Modifier.navigationBarsPadding().height(12.dp))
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
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

// 图片格：缩略图 + 右上角选中勾（选中 = 主色圆形底 + 对勾图标）。
@Composable
private fun ImageCell(file: InAppFile, isSelected: Boolean, onToggle: () -> Unit) {
    Box(
        modifier = Modifier
            .size(inAppPickerThumbSize)
            .clickable(onClick = onToggle),
    ) {
        AsyncImage(
            model = File(file.path),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (isSelected) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Settings_Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(4.dp),
                )
            }
        }
    }
}

// 文件行：图标 + 名称 + 右侧选中勾。
@Composable
private fun DocumentRow(file: InAppFile, isSelected: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 10.dp),
    ) {
        Icon(
            imageVector = AppIcons.Composer_File,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(inAppPickerFileIconSize),
        )
        Text(
            text = file.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isSelected) {
            Icon(
                imageVector = AppIcons.Settings_Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(inAppPickerFileIconSize),
            )
        }
    }
}

// Map 只保存已选身份：取消即删除，数量、按钮可用性与实际提交共用同一集合。
internal fun toggleAttachmentSelection(selected: MutableMap<String, Boolean>, key: String) {
    if (selected.containsKey(key)) selected.remove(key) else selected[key] = true
}
