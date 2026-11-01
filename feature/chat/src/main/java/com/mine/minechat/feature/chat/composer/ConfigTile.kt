package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

// 配置块私有尺寸（集中声明，design/claude/ui-rules.md §3.7）——整块高度/圆角要调档，只改这里
private val tileCorner = 16.dp      // 圆角：比附件按钮 8dp 更圆，读作「气泡」而非「方框」
private val tilePaddingH = 14.dp    // 内距·横
private val tilePaddingV = 14.dp    // 内距·纵（+正文行高 20dp ⇒ 块高 48dp）
private val tileIconSize = 18.dp
private val tileIconGap = 8.dp      // 图标 ↔ 标题
private val tileValueGap = 10.dp    // 标题 ↔ 值的最小间隔

/**
 * 配置块：
 * 一行「图标 + 标题 + 右对齐的当前值」，高 48dp，可点；[onLongClick] 非空时**同时**支持长按
 * （「思考」块：单击档位弹窗 / 长按进详情页）。
 *
 * 为什么不用 `core/designsystem` 的 `CardGroup`：其行卡 = `ListItem` 带 supportingContent 走**两行档**，
 * 每张固定 ~72dp 高且强制满宽，弹窗里叠三张 = 236dp，占掉半屏（用户判「身体太宽」）。
 * 本块单行 48dp，[ConfigSection] 里两块并排 + 一块整宽 ⇒ 合计 106dp，压缩 55%。
 *
 * [value] 靠右并单行省略：并排时块宽仅约半屏，长摘要（如「预设 · 世界书 · 正则」）就地截断，
 * 而 [title] 不带 weight ⇒ 恒按内容占宽、永不被值挤掉。
 *
 * 长按分支的绘制顺序是硬要求：`clip → background → combinedClickable → padding`——
 * 水波（indication）画在本节点之后，因此必须自己先画底再挂手势（M3 `Surface(onClick)` 把背景
 * 画在传入 modifier 之后，直接叠加手势会让水波被底色盖住 = 按下无反馈）。
 */
@Composable
internal fun ConfigTile(
    icon: ImageVector,
    title: String,
    value: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(tileCorner)
    when {
        // 资源属性只读块（思考）：无点击/长按，不挂手势也不出水波。
        onClick == null && onLongClick == null -> Surface(
            modifier = modifier,
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceBright,
        ) {
            ConfigTileContent(icon = icon, title = title, value = value)
        }
        onLongClick == null -> Surface(
            onClick = onClick!!,
            modifier = modifier,
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceBright,
        ) {
            ConfigTileContent(icon = icon, title = title, value = value)
        }
        else -> Box(
            modifier = modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceBright)
                .combinedClickable(onClick = { onClick?.invoke() }, onLongClick = onLongClick),
        ) {
            ConfigTileContent(icon = icon, title = title, value = value)
        }
    }
}

/** 块内容（两种点击形态共用同一份排版，保证长按块与普通块逐像素一致）。 */
@Composable
private fun ConfigTileContent(icon: ImageVector, title: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = tilePaddingH, vertical = tilePaddingV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(tileIconSize),
        )
        Spacer(Modifier.width(tileIconGap))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Spacer(Modifier.width(tileValueGap))
        // 值占满余宽并靠右：短值右对齐，长值在余宽内省略，标题宽度不受影响
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ConfigTilePreview() {
    MineChatTheme {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ConfigTile(
                icon = AppIcons.Model_Thinking,
                title = stringResource(R.string.chat_config_thinking),
                value = stringResource(R.string.chat_config_thinking_off),
                onClick = {},
                modifier = Modifier.weight(1f),
            )
            ConfigTile(
                icon = AppIcons.Settings_Tools,
                title = stringResource(R.string.chat_config_tools),
                value = stringResource(R.string.chat_config_tools_none),
                onClick = {},
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ConfigTileLongValuePreview() {
    MineChatTheme {
        ConfigTile(
            icon = AppIcons.Assistant_TavernBinding,
            title = stringResource(R.string.chat_config_binding),
            value = "预设 · 世界书 · 正则",
            onClick = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}