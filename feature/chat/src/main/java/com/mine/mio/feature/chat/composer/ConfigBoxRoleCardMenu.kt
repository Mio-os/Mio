package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.Assistant
import com.mine.mio.feature.chat.R

private val roleCardMenuCorner = 20.dp
private val roleCardAvatarSize = 24.dp
private val roleCardCheckSize = 18.dp
private val roleCardMaxListHeight = 320.dp

// 角色卡挂载二级菜单：点选即在当前会话挂载/切换/卸载角色卡（由 ConfigBoxMenus 的 MorphPopup 统一承载外框）。
@Composable
internal fun ConfigBoxRoleCardRows(
    assistants: List<Assistant>,
    currentAssistant: Assistant?,
    onMountAssistant: (String?) -> Unit,
    close: () -> Unit,
) {
    Column(
        modifier = Modifier
            .heightIn(max = roleCardMaxListHeight)
            .verticalScroll(rememberScrollState()),
    ) {
        val noneSelected = currentAssistant == null
        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.chat_config_role_card_unmount),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.semantics { selected = noneSelected },
            leadingIcon = { ConfigBoxIcon(AppIcons.Chat_Text) },
            trailingIcon = {
                if (noneSelected) {
                    Icon(
                        imageVector = AppIcons.Settings_Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(roleCardCheckSize),
                    )
                }
            },
            onClick = {
                close()
                if (!noneSelected) onMountAssistant(null)
            },
        )
        assistants.forEach { assistant ->
            val isSelected = currentAssistant?.id == assistant.id
            DropdownMenuItem(
                text = {
                    Text(
                        text = assistant.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier.semantics { selected = isSelected },
                leadingIcon = {
                    EntityIcon(
                        name = assistant.name.trim().take(1).ifBlank { "A" },
                        image = assistant.avatar.takeIf { it.isNotBlank() },
                        style = entityAvatarStyle(roleCardAvatarSize),
                    )
                },
                trailingIcon = {
                    if (isSelected) {
                        Icon(
                            imageVector = AppIcons.Settings_Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(roleCardCheckSize),
                        )
                    }
                },
                onClick = {
                    close()
                    if (!isSelected) onMountAssistant(assistant.id)
                },
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 320)
@Composable
private fun RoleCardMenuPreview() {
    MioTheme {
        val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
        Column(Modifier.surface(style, RoundedCornerShape(roleCardMenuCorner), null)) {
            ConfigBoxRoleCardRows(
                assistants = listOf(
                    Assistant("a1", "阿澄", ""),
                    Assistant("a2", "架构顾问", ""),
                ),
                currentAssistant = Assistant("a1", "阿澄", ""),
                onMountAssistant = {},
                close = {},
            )
        }
    }
}
