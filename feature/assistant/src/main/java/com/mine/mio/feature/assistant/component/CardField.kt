package com.mine.mio.feature.assistant.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

// 角色卡字段卡私有尺寸（16dp 卡内边距）
private val CardFieldPadding = 16.dp

// 角色卡字段卡：标题 + 输入框的卡片式字段（单行/多行同走 EditorTextField）。
@Composable
internal fun CardField(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    label: String? = null,
    minLines: Int = 1,
    maxLines: Int = 5,
    singleLine: Boolean = false,
    placeholder: String? = null,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val cardShape = shapes.shapeFor(shapes.mediumCorner)
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(cardStyle, cardShape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CardFieldPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
            }
            // 单行/多行同走公共件：label 小字口径与多行分支一致
            EditorTextField(
                label = label,
                value = value,
                onValueChange = onValueChange,
                minLines = if (singleLine) 1 else minLines,
                maxLines = maxLines,
                placeholder = placeholder,
                labelStyle = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CardFieldPreview() {
    MioTheme {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            CardField(
                title = "角色名称",
                value = "艾莉丝",
                onValueChange = {},
                singleLine = true,
            )
            CardField(
                title = "角色描述",
                value = "一位来自北方的旅行骑士……",
                onValueChange = {},
                minLines = 3,
                maxLines = 6,
            )
        }
    }
}
