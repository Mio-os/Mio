package com.mine.minechat.feature.settings

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.feature.settings.component.FontPreview
import com.mine.minechat.feature.settings.component.FontSlotGroup
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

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
        EditorTextField(
            label = stringResource(R.string.settings_font_group_name),
            value = currentGroup.name,
            onValueChange = { currentGroup = currentGroup.copy(name = it) },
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
