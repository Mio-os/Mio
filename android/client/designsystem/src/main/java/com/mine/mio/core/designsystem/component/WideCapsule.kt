package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.styleColors

// 与 ModelCapsule 对齐的胶囊前缀图标尺寸（20dp）
private val WideCapsuleIconSize = 20.dp

// 宽胶囊：可选前缀图标 + 单行文本（null 显示占位、次色）——背景图 / 预设 / 知识库 / 工作区绑定共用样式
@Composable
fun WideCapsule(
    text: String?,
    noneText: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
) {
    // 填充归 CPU 插槽 SurfaceSlot.ControlInset 收口（纯新拟态自动呈内凹母板槽、经典保持 surfaceContainerHigh）
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), pillShape)
            .clip(pillShape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(WideCapsuleIconSize),
                )
            }
            ScrollableSingleLineText(
                text = text ?: noneText,
                style = MaterialTheme.typography.bodyMedium,
                color = if (text == null) MaterialTheme.textColors.secondary else MaterialTheme.textColors.primary,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Shared description and value layout for model, preset and tool configuration. */
@Composable
fun ConfigurationValue(description: String, capsule: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(description, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.textColors.secondary)
        capsule()
    }
}

@Preview(showBackground = true)
@Composable
private fun WideCapsulePreview() {
    MioTheme {
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
        ) {
            WideCapsule(text = "bg_av_1725358800.png", noneText = "未选择")
            WideCapsule(text = null, noneText = "未选择")
        }
    }
}
