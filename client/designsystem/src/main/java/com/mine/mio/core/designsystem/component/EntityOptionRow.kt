package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors

// 单选候选项行：行首 EntityIcon + 名称（可选副标题）+ 行尾 RadioButton，整行可点；
// onClick 提交语义由调用方自定义（暂选后确定 / 点选即生效皆适用）
@Composable
fun EntityOptionRow(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    // 可选图标配置；不传 = 名称首字 + SurfaceBright 头像底
    icon: EntityIconSpec? = null,
    subtitleMaxLines: Int = 1,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes.shapeFor(Dimens.cardGroupInnerCorner))
            .clickable(onClick = onClick)
            .padding(vertical = Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        if (icon != null) {
            EntityIcon(
                name = icon.name,
                image = icon.image,
                type = icon.type,
                style = icon.style,
            )
        } else {
            EntityIcon(
                name = name,
                style = entityAvatarStyle(Dimens.entityOptionRowAvatarSize),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        RadioButton(selected = selected, onClick = null)
    }
}

@Preview(showBackground = true)
@Composable
private fun EntityOptionRowPreview() {
    MioTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            EntityOptionRow(name = "角色扮演增强", selected = true, onClick = {})
            EntityOptionRow(name = "不绑定", selected = false, onClick = {})
        }
    }
}
