package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.styleColors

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
        MioDropdownMenu(
            expanded = menu.expanded,
            onDismissRequest = menu::dismiss,
            shape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.largeCorner),
        ) {
            choices.forEach { (id, title) ->
                val selected = title == value || id == value
                MioDropdownMenuItem(
                    text = {
                        Text(
                            text = title,
                            color = if (selected) MaterialTheme.styleColors.colorScheme.primary else Color.Unspecified,
                        )
                    },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                                contentDescription = null,
                                tint = MaterialTheme.styleColors.colorScheme.primary,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = { menu.dismiss(); select(id) },
                )
            }
        }
    }
}
