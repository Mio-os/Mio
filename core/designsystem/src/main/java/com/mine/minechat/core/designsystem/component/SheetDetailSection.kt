package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors

// 分区右侧动作按钮的横内边距（与详情页标头动作同款紧凑度）
private val DetailSectionActionPadding = 12.dp

// 详情页分区：小标题（primary，右可带动作）+ surfaceBright 圆角卡；各详情弹层共用
@Composable
fun SheetDetailSection(
    title: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Dimens.cardGroupTitleStart),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.textColors.link,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null) {
                TextButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = DetailSectionActionPadding, vertical = 0.dp),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        val sectionShape = RoundedCornerShape(Dimens.cardGroupCorner)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .surface(solidStyle(SchemeColorSlot.SurfaceBright), sectionShape),
            shape = sectionShape,
            color = Color.Transparent,
        ) {
            Column(
                modifier = Modifier.padding(Dimens.spacingM),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                content = content,
            )
        }
    }
}
