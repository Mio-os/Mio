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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens

/** 分区右侧动作按钮的横内边距（与详情页标头动作同款紧凑度）。 */
private val DetailSectionActionPadding = 12.dp

/**
 * 详情页分区：小标题（primary titleSmall，右可带动作）+ surfaceBright 圆角卡。
 * 与助手思考子页四分区同构，但自持于 designsystem（chat 弹窗各详情页 + 记忆 sheet 页共用）。
 * 2026-10-27 自 [SheetDetailPage.kt] 拆出守 300 行硬门——公共 API（同包同签名）不变，调用点零改动。
 */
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
                color = MaterialTheme.colorScheme.primary,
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
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Dimens.cardGroupCorner),
            color = MaterialTheme.colorScheme.surfaceBright,
        ) {
            Column(
                modifier = Modifier.padding(Dimens.spacingM),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                content = content,
            )
        }
    }
}
