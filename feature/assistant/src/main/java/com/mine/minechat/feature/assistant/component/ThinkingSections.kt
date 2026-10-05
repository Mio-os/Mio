package com.mine.minechat.feature.assistant.component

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.component.editorFieldColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.assistant.R

// 思考子页私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val MonoFontSize = 13.sp
private val ResetButtonContentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)

/**
 * 分区标题行：对齐 CardGroup 标题样式（primary titleSmall + 右侧动作按钮同色继承），
 * 思考页四分区共用；[actionLabel] 为 null 时纯标题。
 */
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
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null) {
            TextButton(onClick = onAction, contentPadding = ResetButtonContentPadding) {
                Text(actionLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** 分区卡片容器：与 CardGroup 同款 surfaceBright 圆角气泡。 */
@Composable
internal fun ThinkingSectionCard(content: @Composable ColumnScope.() -> Unit) {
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

/** 分区外壳：标题 + 卡片竖排（对外是 SettingsPage 滚动列里的一个分区单元）。 */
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

/**
 * ① 请求体模板分区：等宽多行编辑（光标跟随标准框 + 编辑器配色）+ 占位符提示。
 * 模板自由编辑，`$think`（任意 `$名称`）在发送时被替换为当前档位的值。
 */
@Composable
internal fun ThinkingTemplateSection(
    template: String,
    onTemplateChange: (String) -> Unit,
    onReset: () -> Unit,
) {
    ThinkingSection(
        title = stringResource(R.string.assistant_thinking_template_section),
        actionLabel = stringResource(R.string.assistant_thinking_template_reset),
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
            text = stringResource(R.string.assistant_thinking_template_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** ④ 预览分区：只读等宽文本实时显示占位符替换结果（发送时自动合并进请求体，无复制）。 */
@Composable
internal fun ThinkingPreviewSection(body: String) {
    ThinkingSection(title = stringResource(R.string.assistant_thinking_preview_section)) {
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = MonoFontSize,
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.assistant_thinking_preview_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ThinkingSectionsPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            ThinkingTemplateSection(template = "{\n  \"reasoning_effort\": \$think\n}", onTemplateChange = {}, onReset = {})
            ThinkingPreviewSection(body = "{\n  \"reasoning_effort\": \"low\"\n}")
        }
    }
}
