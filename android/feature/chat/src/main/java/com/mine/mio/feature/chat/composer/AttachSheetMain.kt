package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.chat.R

// 附件区私有尺寸（集中声明，design/claude/ui-rules.md §3.7）；
// 横向内边距 20dp：四按钮一行收窄适配（4×(24+40) + 3×16 间隔 = 304dp ≤ 360dp 窄屏）。
private val attachButtonMinWidth = 48.dp
private val attachIconSize = 24.dp
private val attachButtonPadding = 8.dp
private val attachButtonLabelGap = 2.dp
private val attachButtonCornerRadius = 8.dp
private val attachSheetHozPadding = 16.dp
private val attachButtonGap = 16.dp
private val attachSheetBottomSpace = 12.dp

// 附件浮层主面：四个图文入口，窄屏/大字体超宽时横向滚动。
@Composable
internal fun AttachSheetMain(
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onFile: () -> Unit,
    onInApp: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    Column {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = attachSheetHozPadding, vertical = attachSheetBottomSpace),
            horizontalArrangement = Arrangement.spacedBy(attachButtonGap, Alignment.CenterHorizontally),
        ) {
            AttachButton(
                icon = iconPack.resolve(MioIconKey.AttachCamera),
                label = stringResource(R.string.chat_attach_camera),
                onClick = onCamera,
            )
            AttachButton(
                icon = iconPack.resolve(MioIconKey.AttachImage),
                label = stringResource(R.string.chat_attach_gallery),
                onClick = onGallery,
            )
            AttachButton(
                icon = iconPack.resolve(MioIconKey.AttachFile),
                label = stringResource(R.string.chat_attach_file),
                onClick = onFile,
            )
            AttachButton(
                icon = iconPack.resolve(MioIconKey.History),
                label = stringResource(R.string.chat_attach_inapp),
                onClick = onInApp,
            )
        }
    }
}

// 附件按钮：上方图标方框 + 下方文字。
@Composable
private fun AttachButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(MaterialTheme.mioShapes.shapeFor(attachButtonCornerRadius))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = androidx.compose.foundation.LocalIndication.current,
                onClick = onClick,
            )
            .widthIn(min = attachButtonMinWidth)
            .padding(vertical = attachButtonPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(attachButtonLabelGap),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(attachIconSize),
        )
        Text(text = label, style = MaterialTheme.typography.bodySmall)
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun AttachSheetMainPreview() {
    MioTheme { AttachSheetMain({}, {}, {}, {}) }
}
