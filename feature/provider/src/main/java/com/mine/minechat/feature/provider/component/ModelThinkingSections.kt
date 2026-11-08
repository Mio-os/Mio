package com.mine.minechat.feature.provider.component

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.component.ThinkingLevelSlider
import com.mine.minechat.core.designsystem.component.editorFieldColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.provider.R

// 思考字段私有尺寸（集中声明）
private val MonoFontSize = 13.sp
private val ResetButtonContentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)

// 分区标题行：左侧标题 + 右侧动作按钮。
@Composable
internal fun ThinkingSectionTitle(
    title: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = Dimens.cardGroupTitleStart,
                top = Dimens.cardGroupTitleVertical,
                bottom = Dimens.cardGroupTitleVertical,
            ),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.link,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null) {
            TextButton(onClick = onAction, contentPadding = ResetButtonContentPadding) {
                Text(actionLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

// 分区卡片容器：surfaceBright 圆角气泡。
@Composable
internal fun ThinkingSectionCard(content: @Composable ColumnScope.() -> Unit) {
    // 填充归 surface 收口（surfaceBright 纯色槽）
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceBright), RoundedCornerShape(Dimens.cardGroupCorner)),
        shape = RoundedCornerShape(Dimens.cardGroupCorner),
        color = Color.Transparent,
    ) {
        Column(
            modifier = Modifier.padding(Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            content = content,
        )
    }
}

// 分区外壳：标题 + 卡片竖排。
@Composable
internal fun ThinkingSection(
    title: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        ThinkingSectionTitle(title = title, actionLabel = actionLabel, onAction = onAction)
        ThinkingSectionCard(content = content)
    }
}

// 请求体模板分区：等宽多行编辑 + 占位符提示。
@Composable
internal fun ThinkingTemplateSection(
    template: String,
    onTemplateChange: (String) -> Unit,
    onReset: () -> Unit,
) {
    ThinkingSection(
        title = stringResource(R.string.model_thinking_template_section),
        actionLabel = stringResource(R.string.model_thinking_template_reset),
        onAction = onReset,
    ) {
        CursorFollowTextField(
            value = template,
            onValueChange = onTemplateChange,
            minLines = 3,
            maxLines = 10,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = MonoFontSize,
            ),
            colors = editorFieldColors(),
        )
        Text(
            text = stringResource(R.string.model_thinking_template_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

// 预览分区：只读等宽文本实时显示占位符替换结果。
@Composable
internal fun ThinkingPreviewSection(body: String) {
    ThinkingSection(title = stringResource(R.string.model_thinking_preview_section)) {
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = MonoFontSize,
            ),
            color = MaterialTheme.textColors.primary,
        )
        Text(
            text = stringResource(R.string.model_thinking_preview_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

// 当前档位分区：滑条本体走 designsystem 公共件。
@Composable
internal fun ThinkingSelectSection(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        ThinkingSectionTitle(title = stringResource(R.string.model_thinking_select_section))
        ThinkingSectionCard {
            ThinkingLevelSlider(
                labels = labels,
                selectedIndex = selectedIndex,
                onSelect = onSelect,
            )
        }
    }
}
