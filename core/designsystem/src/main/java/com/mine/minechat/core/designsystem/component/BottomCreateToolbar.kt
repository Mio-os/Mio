package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface

// 底部悬浮「创建」工具条：圆角胶囊按钮（图标 + 文字）；
// expanded=true 展开文字，收起为纯图标胶囊；供「条目级」页面复用
@Composable
fun BottomCreateToolbar(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
    enabled: Boolean = true,
    icon: ImageVector = AppIcons.Add,
) {
    // 填充归 surface 收口（surfaceContainerHigh 纯色槽）；投影仍由 M3 Surface 承担
    Surface(
        modifier = modifier.surface(
            solidStyle(SchemeColorSlot.SurfaceContainerHigh),
            MaterialTheme.shapes.extraLarge,
        ),
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = Dimens.createToolbarElevation,
        shadowElevation = Dimens.createToolbarElevation,
        color = Color.Transparent,
    ) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .height(Dimens.createToolbarHeight)
                .defaultMinSize(minHeight = Dimens.createToolbarHeight),
            shape = MaterialTheme.shapes.large,
            contentPadding = PaddingValues(horizontal = Dimens.createToolbarContentPadding, vertical = 0.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(imageVector = icon, contentDescription = null)
                AnimatedVisibility(visible = expanded) {
                    Row {
                        Spacer(modifier = Modifier.size(Dimens.spacingS))
                        Text(text = text)
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BottomCreateToolbarPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            BottomCreateToolbar(text = "添加条目", onClick = {})
            BottomCreateToolbar(text = "添加条目", onClick = {}, expanded = false)
        }
    }
}
