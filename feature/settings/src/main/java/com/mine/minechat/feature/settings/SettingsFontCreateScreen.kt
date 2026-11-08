package com.mine.minechat.feature.settings

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.settings.R
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.resolveCustomFontFamily
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import java.io.File

// 新建/编辑自定义字体组：名称 + 英文/中文字体槽 + 保存；字体文件先拷进私有目录再存路径
@Composable
fun SettingsFontCreateScreen(
    fontGroupId: String?,
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isEditing = fontGroupId != null
    val editingGroup = uiState.customFontGroups.find { it.id == fontGroupId }

    // 编辑模式：等字体组从 DataStore 加载出来再建表单，避免首帧闪烁
    if (isEditing && editingGroup == null) {
        SettingsPage(
            title = stringResource(R.string.settings_font_edit),
            onBack = onBack,
        ) {}
        return
    }

    val initialGroup = remember(editingGroup?.id) { editingGroup ?: CustomFontGroup() }

    SettingsFontCreateScreenContent(
        isEditing = isEditing,
        initialGroup = initialGroup,
        onBack = onBack,
        onSave = { group ->
            viewModel.onSaveCustomFontGroup(group)
            onBack()
        },
    )
}

@Composable
private fun SettingsFontCreateScreenContent(
    isEditing: Boolean,
    initialGroup: CustomFontGroup,
    onBack: () -> Unit,
    onSave: (CustomFontGroup) -> Unit,
) {
    var currentGroup by remember(initialGroup.id) { mutableStateOf(initialGroup) }
    val latinLauncher = rememberFontCopyLauncher { currentGroup = currentGroup.copy(latinPath = it) }
    val cjkLauncher = rememberFontCopyLauncher { currentGroup = currentGroup.copy(cjkPath = it) }

    SettingsPage(
        title = stringResource(
            if (isEditing) R.string.settings_font_edit else R.string.settings_font_create,
        ),
        onBack = onBack,
    ) {
        OutlinedTextField(
            value = currentGroup.name,
            onValueChange = { currentGroup = currentGroup.copy(name = it) },
            label = { Text(stringResource(R.string.settings_font_group_name)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        FontPreview(currentGroup.latinPath, currentGroup.cjkPath)

        FontSlotGroup(
            title = stringResource(R.string.settings_font_latin),
            path = currentGroup.latinPath,
            hint = stringResource(R.string.settings_font_latin_hint),
            onPick = { latinLauncher.launch("*/*") },
            onClear = { currentGroup = currentGroup.copy(latinPath = "") },
        )

        FontSlotGroup(
            title = stringResource(R.string.settings_font_cjk),
            path = currentGroup.cjkPath,
            hint = stringResource(R.string.settings_font_cjk_hint),
            onPick = { cjkLauncher.launch("*/*") },
            onClear = { currentGroup = currentGroup.copy(cjkPath = "") },
        )

        Button(
            onClick = { onSave(currentGroup) },
            enabled = currentGroup.name.isNotBlank() &&
                (currentGroup.latinPath.isNotBlank() || currentGroup.cjkPath.isNotBlank()),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.settings_theme_save))
        }
    }
}

// 字体文件选择 launcher：选中后拷进私有目录再回调绝对路径，取消/失败静默忽略
@Composable
private fun rememberFontCopyLauncher(onCopied: (String) -> Unit): ManagedActivityResultLauncher<String, Uri?> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                copyFontToInternal(context, uri)?.let(onCopied)
            }
        }
    }
}

// 实时预览英文槽+中文槽合成的字体
@Composable
private fun FontPreview(latinPath: String, cjkPath: String) {
    val fontFamily = remember(latinPath, cjkPath) { resolveCustomFontFamily(latinPath, cjkPath) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_theme_preview),
            style = MaterialTheme.typography.titleSmall,
        )
        // 填充归 surface 收口（surfaceBright 纯色槽）
        val previewShape = RoundedCornerShape(16.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(previewShape)
                .surface(solidStyle(SchemeColorSlot.SurfaceBright), previewShape)
                .padding(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "你好,Mine 世界",
                    fontFamily = fontFamily,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = "The quick brown fox 123",
                    fontFamily = fontFamily,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.secondary,
                )
            }
        }
    }
}

// 单个字体槽分区：标题 + 未选择时的「添加」/ 已选择时的文件名 + 更换 + 移除
@Composable
private fun FontSlotGroup(
    title: String,
    path: String,
    hint: String,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    CardGroup(title = { Text(title) }) {
        item(
            headlineContent = {
                Text(
                    text = if (path.isBlank()) stringResource(R.string.settings_font_none) else File(path).name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = { Text(hint) },
            trailingContent = {
                if (path.isBlank()) {
                    FilledTonalButton(onClick = onPick) {
                        Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.settings_font_add))
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onPick) {
                            Text(stringResource(R.string.settings_font_change))
                        }
                        IconButton(onClick = onClear) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = stringResource(R.string.settings_font_remove),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsFontCreateScreenPreview() {
    MineChatTheme {
        SettingsFontCreateScreenContent(
            isEditing = false,
            initialGroup = CustomFontGroup(),
            onBack = {},
            onSave = {},
        )
    }
}