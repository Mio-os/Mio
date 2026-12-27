package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.editorFieldShape
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

// 编辑表单三件套：世界书条目 / 预设条目 / 正则脚本编辑器共用；
// 配色统一走 editorFieldColors / editorSwitchColors，多行分支委托 CursorFollowTextField

// 多行区行数上限（编辑器统一 12 行，到顶后框内部滚动）
private const val EditorFieldMaxLines = 12

/** 输入框统一配色，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 派发。 */
@Composable
fun editorFieldColors(): TextFieldColors =
    LocalMioStyleKit.current.controlRenderer.editorFieldColors()

/** 只读锁定态配色，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 派发。 */
@Composable
fun readOnlyEditorFieldColors(): TextFieldColors =
    LocalMioStyleKit.current.controlRenderer.readOnlyEditorFieldColors()

// 开关统一配色：全 App 一个风格 = Material3 默认（开 = primary 轨道，关 = 中性轨道）
@Composable
fun editorSwitchColors() = SwitchDefaults.colors()

// 文本输入行（全项目唯一标准）：minLines>1 时为多行区（光标跟随标准框），否则单行；
// isError/supportingText/maxLines 两分支同口径生效；visualTransformation 仅单行分支
// （多行走的 OutlinedTextField(state=) 重载无此参数，项目内也无多行遮蔽场景）
//
@Composable
fun EditorTextField(
    label: String?,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
    maxLines: Int = EditorFieldMaxLines,
    placeholder: String? = null,
    readOnly: Boolean = false,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    labelStyle: TextStyle? = null,
    textStyle: TextStyle? = null,
    isError: Boolean = false,
    supportingText: String? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    colors: TextFieldColors? = null,
) {
    val resolvedColors = colors ?: if (readOnly) readOnlyEditorFieldColors() else editorFieldColors()
    if (minLines > 1) {
        // 多行走公共光标跟随框：限高后框内滚 + 光标始终滚进可见区
        CursorFollowTextField(
            value = value,
            onValueChange = onValueChange,
            label = label,
            modifier = modifier,
            minLines = minLines,
            maxLines = maxLines,
            placeholder = placeholder,
            readOnly = readOnly,
            enabled = enabled,
            keyboardType = keyboardType,
            labelStyle = labelStyle,
            textStyle = textStyle ?: MaterialTheme.typography.bodyLarge,
            isError = isError,
            supportingText = supportingText,
            trailingIcon = trailingIcon,
            shape = editorFieldShape(),
            colors = resolvedColors,
        )
    } else {
        SingleLineEditorTextField(
            label = label,
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            placeholder = placeholder,
            readOnly = readOnly,
            enabled = enabled,
            keyboardType = keyboardType,
            visualTransformation = visualTransformation,
            labelStyle = labelStyle,
            textStyle = textStyle ?: LocalTextStyle.current,
            isError = isError,
            supportingText = supportingText,
            trailingIcon = trailingIcon,
            colors = resolvedColors,
        )
    }
}

// 只读下拉行：ExposedDropdownMenuBox，options 为 (值, 显示文案) 对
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
    val insetWell = LocalMioStyleKit.current.controlTheme.fieldUsesInsetWell
    val fieldShape = editorFieldShape()
    val engine = LocalSurfaceEngine.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        if (insetWell) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = Dimens.spacingXs),
            )
        }
        val isForeground = LocalNavForeground.current
        LaunchedEffect(expanded, isForeground) {
            if (expanded && !isForeground) expanded = false
        }
        ExposedDropdownMenuBox(
            expanded = expanded && enabled && isForeground,
            onExpandedChange = { if (enabled && isForeground) expanded = !expanded },
        ) {
            val wellMod = if (insetWell) {
                Modifier.surface(engine.surface(SurfaceSlot.ControlInset, null), fieldShape)
            } else {
                Modifier
            }
            Box(modifier = Modifier.fillMaxWidth().then(wellMod)) {
                OutlinedTextField(
                    value = options.firstOrNull { it.first == valueKey }?.second ?: valueKey,
                    onValueChange = {},
                    readOnly = true,
                    enabled = enabled,
                    label = if (insetWell) null else ({ Text(label) }),
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    shape = fieldShape,
                    colors = editorFieldColors(),
                )
            }
            ExposedDropdownMenu(
                expanded = expanded && enabled && isForeground,
                onDismissRequest = { expanded = false },
                shape = fieldShape,
                containerColor = engine.dialogContainerColor(MaterialTheme.colorScheme.surfaceContainer),
            ) {
                options.forEach { (key, text) ->
                    val selected = key == valueKey
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = text,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified,
                            )
                        },
                        trailingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            onValueChange(key)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun EditorFieldsPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            EditorTextField(label = "标题", value = "示例条目", onValueChange = {})
            EditorTextField(label = "内容", value = "多行文本", onValueChange = {}, minLines = 4)
            EditorDropdownField(
                label = "注入位置",
                valueKey = "1",
                options = listOf("0" to "角色定义前", "1" to "角色定义后"),
                onValueChange = {},
            )
        }
    }
}
