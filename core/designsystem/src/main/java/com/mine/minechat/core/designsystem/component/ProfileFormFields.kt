package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors

@Composable
fun ProfileConnectionSection(
    address: @Composable () -> Unit,
    path: (@Composable () -> Unit)? = null,
    keyField: @Composable () -> Unit,
    actions: (@Composable () -> Unit)? = null,
) {
    SheetDetailSection("服务连接") {
        address()
        path?.invoke()
        keyField()
        actions?.invoke()
    }
}

@Composable
fun ProfileTemplatePath(path: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingXs, vertical = Dimens.spacingXs),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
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
