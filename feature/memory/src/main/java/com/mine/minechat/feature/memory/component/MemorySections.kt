package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 记忆文件行集（全局/助手/会话三处复用，两次法则上提）：EntityCard 行 + 行尾「常驻」开关 + 日期。
 * name 即标题；supporting = description（有则显示）。
 *
 * [onTogglePin] 非 null 时行尾出现常驻开关——**只影响注入池归属**（`{{memory_*}}`/`{{profile_*}}`），
 * 不改变文件本身、不影响工具寻址与列表排序。
 */
internal fun CardGroupScope.memoryFileItems(
    files: List<MemoryFile>,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onTogglePin: ((MemoryFile, Boolean) -> Unit)? = null,
) {
    files.forEach { file ->
        item(
            onClick = { onFileClick(file.name, file.category) },
            leadingContent = { EntityIcon(name = file.name) },
            headlineContent = { Text(file.name) },
            supportingContent = if (file.description.isBlank()) null else {
                { Text(file.description) }
            },
            trailingContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(PinTrailingSpacing),
                ) {
                    onTogglePin?.let { toggle ->
                        PinSwitch(file = file, onToggle = toggle)
                    }
                    Text(
                        text = file.updatedAt.toDateString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            },
        )
    }
}

/**
 * 常驻开关（注入池归属）。行内 Switch 自消费点击、不穿透到整卡；
 * 带无障碍描述——否则读屏只念「开关」，用户不知道它管什么。
 */
@Composable
internal fun PinSwitch(file: MemoryFile, onToggle: (MemoryFile, Boolean) -> Unit) {
    val desc = stringResource(R.string.memory_pin_switch)
    Switch(
        checked = file.pinned,
        onCheckedChange = { onToggle(file, it) },
        modifier = Modifier.semantics { contentDescription = desc },
        thumbContent = null,
    )
}

/** 行尾开关与日期间距（私有尺寸，不进公共 Dimens）。 */
private val PinTrailingSpacing = 8.dp

private val dateFormatter = DateTimeFormatter.ofPattern("MM-dd")

private fun Long.toDateString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormatter)

@Preview(showBackground = true)
@Composable
private fun MemoryFileItemsPreview() {
    MineChatTheme {
        CardGroup {
            memoryFileItems(
                files = listOf(
                    MemoryFile(
                        category = MemoryCategory.PROFILE,
                        name = "饮食",
                        content = "---\nname: 饮食\n---\n- 不吃香菜",
                        description = "口味偏好",
                        updatedAt = System.currentTimeMillis(),
                        pinned = true,
                    ),
                    MemoryFile(
                        category = MemoryCategory.PROFILE,
                        name = "作息",
                        content = "---\nname: 作息\n---\n- 早睡",
                        description = "作息习惯",
                        updatedAt = System.currentTimeMillis(),
                    ),
                ),
                onFileClick = { _, _ -> },
                onTogglePin = { _, _ -> },
            )
        }
    }
}
