package com.mine.mio.feature.settings.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.component.bindingItem
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.feature.settings.R
import kotlin.math.roundToInt
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioSlider
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing

private val BackgroundThumbSize = 36.dp
private val BackgroundThumbCorner = 8.dp
private val PickerListMaxHeight = 200.dp
private val OpacitySliderWidth = 140.dp

// 背景主设置组：动态渐变开关 + 全局配置同款「聊天背景」绑定胶囊（短按切换或更改，长按删除）。
@Composable
internal fun BackgroundSettingsGroup(
    settings: ChatBackgroundSettings,
    onGradientToggle: (Boolean) -> Unit,
    onBackgroundClick: () -> Unit,
    onBackgroundLongClick: () -> Unit,
) {
    val activeLabel = settings.activeBackground
        .takeIf { !settings.useGradientBackground && it.isNotBlank() }
        ?.let { path -> path.substringAfterLast('/').ifBlank { path } }
    val iconPack = LocalMioIconPack.current

    CardGroup(title = { Text(stringResource(R.string.settings_sub_background)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.settings_background_gradient)) },
            supportingContent = { Text(stringResource(R.string.settings_background_gradient_desc)) },
            trailingContent = { MioSwitch(checked = settings.useGradientBackground, onCheckedChange = onGradientToggle) },
        )
        bindingItem(
            title = { stringResource(R.string.settings_item_background) },
            boundName = activeLabel,
            noneText = { stringResource(R.string.settings_background_none) },
            onClick = onBackgroundClick,
            onLongClick = onBackgroundLongClick.takeIf { settings.activeBackground.isNotBlank() },
            description = { stringResource(R.string.settings_background_binding_desc) },
            leadingIcon = iconPack.resolve(MioIconKey.AttachImage),
        )
    }
}

@Composable
internal fun BackgroundPreviewCard(background: String) {
    AsyncImage(
        model = background,
        contentDescription = null,
        contentScale = ContentScale.FillWidth,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.groupOuterCorner)),
    )
}

@Composable
internal fun BackgroundOpacityGroup(
    opacity: Float,
    onOpacityChange: (Float) -> Unit,
) {
    CardGroup {
        item(
            headlineContent = { Text(stringResource(R.string.settings_background_opacity)) },
            supportingContent = { Text("${(opacity * 100).roundToInt()}%") },
            trailingContent = {
                MioSlider(
                    value = opacity,
                    onValueChange = onOpacityChange,
                    valueRange = 0f..1f,
                    modifier = Modifier.width(OpacitySliderWidth),
                )
            },
        )
    }
}

// 聊天背景选择/添加弹窗：已有图时支持一键切换/删除；底部对称两按钮「相册选择」|「图片链接」单行不换行。
@Composable
internal fun BackgroundPickerDialog(
    settings: ChatBackgroundSettings,
    onSelectImage: (String) -> Unit,
    onDeleteImage: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onConfirmUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var showUrlDialog by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }

    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_item_background)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m)) {
                if (settings.savedBackgrounds.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = PickerListMaxHeight),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                    ) {
                        items(settings.savedBackgrounds, key = { it }) { path ->
                            val selected = !settings.useGradientBackground && settings.activeBackground == path
                            val thumbShape = MaterialTheme.mioShapes.shapeFor(BackgroundThumbCorner)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(thumbShape)
                                    .clickable { onSelectImage(path) }
                                    .padding(vertical = MaterialTheme.mioSpacing.xs, horizontal = MaterialTheme.mioSpacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
                            ) {
                                AsyncImage(
                                    model = path,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(BackgroundThumbSize)
                                        .clip(thumbShape),
                                )
                                Text(
                                    text = path.substringAfterLast('/').ifBlank { path },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) ValuePill(text = stringResource(R.string.settings_background_active))
                                MioIconButton(onClick = { onDeleteImage(path) }) {
                                    Icon(
                                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                                        contentDescription = stringResource(R.string.settings_background_remove_title),
                                        modifier = Modifier.size(MaterialTheme.mioIcons.lg),
                                    )
                                }
                            }
                        }
                    }
                    MioDivider()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
                ) {
                    MioButton(onClick = onPickPhoto, modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_background_photo),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    MioOutlinedButton(
                        onClick = {
                            url = ""
                            showUrlDialog = true
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_background_link),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {},
    )

    if (showUrlDialog) {
        val urlError = if (url.isNotBlank()) com.mine.mio.core.model.validateHttpUrl(url, "图片链接") else null
        TextInputDialog(
            title = stringResource(R.string.settings_background_url_title),
            value = url,
            onValueChange = { url = it },
            placeholder = stringResource(R.string.settings_background_url_hint),
            confirmLabel = stringResource(R.string.settings_background_save),
            confirmEnabled = url.isNotBlank() && urlError == null,
            isError = urlError != null,
            supportingText = urlError,
            onConfirm = {
                if (com.mine.mio.core.model.validateHttpUrl(url, "图片链接") == null) {
                    onConfirmUrl(url.trim())
                    showUrlDialog = false
                }
            },
            onDismiss = { showUrlDialog = false },
        )
    }
}
