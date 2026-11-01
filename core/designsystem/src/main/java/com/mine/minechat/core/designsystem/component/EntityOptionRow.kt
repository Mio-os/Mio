package com.mine.minechat.core.designsystem.component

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
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 单选候选项行：
 * 行首统一 [EntityIcon] + 名称（可选副标题）+ 行尾 [RadioButton] 单选圆圈
 * （选中 = 圆圈中心标记，非对勾）。整行可点，[onClick] 的提交语义由调用方
 * 自定义——点行暂选后「确定」提交（Tavern 绑定）或点选即生效（本地工具绑定）皆适用。
 *
 * [subtitle] 非空时名称下方补一行灰字（如协议名后面的端点说明）——用于「两个选项名字很像、
 * 必须解释差异」的场合（OpenAI chat completions vs OpenAI response）。
 * [icon] 可选图标配置；不传 = 名称首字 + SurfaceBright 头像底（保持原 AvatarCircle 观感）。
 */
@Composable
fun EntityOptionRow(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    /** 可选图标配置；不传 = 名称首字 + SurfaceBright 头像底。 */
    icon: EntityIconSpec? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dimens.cardGroupInnerCorner))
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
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
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            EntityOptionRow(name = "角色扮演增强", selected = true, onClick = {})
            EntityOptionRow(name = "不绑定", selected = false, onClick = {})
        }
    }
}
