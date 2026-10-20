package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 编辑表单三件套（对齐 MR EntryLineField/EntryToggle/EntryDropdown 与
 * RegexTextField/RegexToggleField/RegexDropdownField 的同款实现）：
 * 世界书条目 / 预设条目 / 正则脚本编辑器共用（两次法则 → 上提公共组件）。
 * 配色统一走 [editorFieldColors] / [editorSwitchColors]，尺寸走 `Dimens.editorField*`；
 * 多行分支（minLines>1）委托 [CursorFollowTextField] 标准框（光标跟随 + 限高内滚）。
 */

/** 多行区行数上限（编辑器统一 12 行，到顶后框内部滚动）。 */
private const val EditorFieldMaxLines = 12

/** 输入框统一配色：透明容器 + 描边/聚焦 label/光标 = primary、失焦/失能描边 = outline
 *  （**真·对齐 M3 OutlinedTextField 出厂默认**——旧实现失焦描边误用 outlineVariant 浅一档，
 *  Claude 主题下 E5E1D6 与弹窗底 EDEAE0 明度差 ~3% 描边近乎隐形（暗色 3A372F vs 343230 同色），
 *  2026-10-21 修正归 `outline` 槽 = rikkahub 全线裸出厂同款；失焦 label/占位仍留编辑器灰系，
 *  错误态槽位未覆写 = M3 默认 error 红）。 */
@Composable
fun editorFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    disabledTextColor = MaterialTheme.colorScheme.outline,
    cursorColor = MaterialTheme.colorScheme.primary,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
    disabledBorderColor = MaterialTheme.colorScheme.outline,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.outline,
    focusedPlaceholderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
    unfocusedPlaceholderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
)

/**
 * 开关统一配色：全 App 一个风格 = Material3 默认（开 = primary 轨道 + onPrimary 滑块，
 * 关 = 中性轨道），与设置页等无参 Switch 完全同款；开/关有明确颜色区分，
 * 不学 MR 的单色描边风格（编辑器语境开关曾照搬 MR，ON 态发白无区分，已纠正）。
 */
@Composable
fun editorSwitchColors() = SwitchDefaults.colors()

/** 文本输入行：minLines>1 时为多行区（光标跟随标准框，最多 [EditorFieldMaxLines] 行），否则单行。
 *  [isError]/[supportingText] 为错误态（描边/提示文字走 M3 默认 error 红），仅单行分支生效——
 *  多行编辑器暂无错误态调用方（两次法则，需要时再扩 CursorFollowTextField）。 */
@Composable
fun EditorTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
    placeholder: String? = null,
    readOnly: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    if (minLines > 1) {
        // 多行走公共光标跟随框：限高后框内滚 + 光标始终滚进可见区。
        // （老 String-value OutlinedTextField 拿不到框内 ScrollState，光标会跑出可见区——
        // 预设/正则/世界书多行输入框缺陷的根因，统一在此修复。）
        CursorFollowTextField(
            value = value,
            onValueChange = onValueChange,
            label = label,
            modifier = modifier,
            minLines = minLines,
            maxLines = EditorFieldMaxLines,
            placeholder = placeholder,
            readOnly = readOnly,
            keyboardType = keyboardType,
            shape = RoundedCornerShape(Dimens.editorFieldCorner),
            colors = editorFieldColors(),
        )
    } else {
        OutlinedTextField(
            value = value,
            onValueChange = if (readOnly) { _ -> } else onValueChange,
            readOnly = readOnly,
            label = { Text(label) },
            placeholder = placeholder?.let { { Text(it) } },
            modifier = modifier.fillMaxWidth(),
            // singleLine=true 才是真单行：关软换行（超宽横向滚动跟随光标，不再折进不可见行）
            // + 回车转 IME 动作不插 \n；minLines/maxLines=1 只锁高度、这两个坑都在
            singleLine = true,
            isError = isError,
            supportingText = supportingText?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            shape = RoundedCornerShape(Dimens.editorFieldCorner),
            colors = editorFieldColors(),
        )
    }
}

/** 开关行：surfaceContainerHigh 圆角底 + 左文字右 Switch。 */
@Composable
fun EditorToggleField(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dimens.editorFieldCorner))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = Dimens.editorFieldPaddingH, vertical = Dimens.editorFieldPaddingV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = editorSwitchColors(),
        )
    }
}

/** 只读下拉行：ExposedDropdownMenuBox，options 为 (值, 显示文案) 对。 */
@Composable
fun EditorDropdownField(
    label: String,
    valueKey: String,
    options: List<Pair<String, String>>,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = !expanded },
    ) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == valueKey }?.second ?: valueKey,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            shape = RoundedCornerShape(Dimens.editorFieldCorner),
            colors = editorFieldColors(),
        )
        ExposedDropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { (key, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        onValueChange(key)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun EditorFieldsPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            EditorTextField(label = "标题", value = "示例条目", onValueChange = {})
            EditorTextField(label = "内容", value = "多行文本", onValueChange = {}, minLines = 4)
            EditorToggleField(label = "始终激活", checked = true, onCheckedChange = {})
            EditorDropdownField(
                label = "注入位置",
                valueKey = "1",
                options = listOf("0" to "角色定义前", "1" to "角色定义后"),
                onValueChange = {},
            )
        }
    }
}
