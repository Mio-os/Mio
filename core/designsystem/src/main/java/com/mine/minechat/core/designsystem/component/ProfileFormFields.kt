package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors

/** Stateless fields for the grouped provider forms. The page owns all values and actions. */
@Composable
fun ProfileTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    inline: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    minLines: Int = 1,
) {
    val colors = editorFieldColors().copy(unfocusedIndicatorColor = Color.Transparent)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (inline) Text(label, modifier = Modifier.weight(0.4f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.secondary)
        EditorTextField(
            label = if (inline) null else label,
            value = value,
            onValueChange = onValueChange,
            modifier = if (inline) Modifier.weight(0.6f).semantics { contentDescription = label } else Modifier,
            textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = if (inline) TextAlign.End else TextAlign.Start),
            keyboardType = keyboardType,
            visualTransformation = visualTransformation,
            placeholder = placeholder,
            supportingText = supportingText,
            isError = isError,
            minLines = minLines,
            colors = colors,
        )
    }
}

@Composable
fun ProfileConnectionSection(
    address: @Composable () -> Unit,
    path: (@Composable () -> Unit)? = null,
    keyField: @Composable () -> Unit,
    actions: (@Composable () -> Unit)? = null,
) {
    SheetDetailSection("服务连接") {
        address()
        if (path != null) {
            HorizontalDivider()
            path()
        }
        HorizontalDivider()
        keyField()
        actions?.invoke()
    }
}

@Composable
fun ProfileTemplatePath(path: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.spacingM)) {
        Text("模板请求路径", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.textColors.secondary)
        Text(path, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ProfileChoiceRow(label: String, value: String, choices: List<Pair<String, String>>, select: (String) -> Unit) {
    val menu = rememberAppPopoverState()
    AppPopover(state = menu) {
        ReadOnlyFieldRow(label, value, onClick = if (choices.isEmpty()) null else menu::toggle)
        DropdownMenu(expanded = menu.expanded, onDismissRequest = menu::dismiss, properties = PopupProperties(focusable = false)) {
            choices.forEach { (id, title) ->
                DropdownMenuItem(text = { Text(title) }, onClick = { menu.dismiss(); select(id) })
            }
        }
    }
}
