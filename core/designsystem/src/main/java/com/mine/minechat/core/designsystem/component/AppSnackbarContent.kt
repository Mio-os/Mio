package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot

// 提示条本体：满宽横条、文字左对齐，表面风格语义双槽（snackbarSuccess/snackbarError）；
// 收起超行出「详情」、展开限高内滚、点条身固定。本文件只管「条长什么样」，宿主/计时在 AppSnackbar.kt
@Composable
internal fun AppSnackbarContent(
    message: String,
    type: AppSnackbarType,
    glassBlur: Boolean,
    pinned: Boolean,
    expanded: Boolean,
    onPin: () -> Unit,
    onToggleExpanded: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val engine = LocalSurfaceEngine.current
    val style = when (type) {
        AppSnackbarType.Success -> engine.surface(SurfaceSlot.SnackbarSuccess, null)
        AppSnackbarType.Error -> engine.surface(SurfaceSlot.SnackbarError, null)
    }
    // 字色：语义饱和档（明暗镜像自动取对值）
    val contentColor = when (type) {
        AppSnackbarType.Success -> MaterialTheme.extendColors.green7
        AppSnackbarType.Error -> MaterialTheme.extendColors.red6
    }
    val shape = RoundedCornerShape(Dimens.snackbarCornerRadius)
    // 换文案即重置折叠判定；展开态不复用收起态的溢出结论
    var overflowed by remember(message) { mutableStateOf(false) }
    Surface(
        modifier = modifier.surface(style, shape),
        shape = shape,
        // Surface 只做壳；填充/描边/投影全由 Modifier.surface 装配
        color = Color.Transparent,
        contentColor = contentColor,
    ) {
        // 高度动画挂在内侧：圆角/描边由 Surface 拥有
        Column(modifier = Modifier.animateContentSize()) {
            Row(verticalAlignment = Alignment.Top) {
                SnackbarMessage(
                    message = message,
                    expanded = expanded,
                    onPin = onPin,
                    onOverflowChange = { overflowed = it },
                    modifier = Modifier.weight(1f),
                )
                SnackbarCloseButton(
                    onClick = onDismiss,
                    tint = contentColor,
                    borderColor = style.stroke?.color ?: contentColor,
                    modifier = Modifier.padding(
                        top = Dimens.snackbarCloseTopPadding,
                        end = Dimens.snackbarCloseEndPadding,
                    ),
                )
            }
            if (expanded || overflowed) {
                SnackbarFooter(
                    pinned = pinned,
                    expanded = expanded,
                    onToggleExpanded = onToggleExpanded,
                )
            }
        }
    }
}

// 正文：收起态限行、展开态全文；点按整块 = 固定；展开时限高滚动。
// 溢出判定走 onTextLayout.hasVisualOverflow（真截断才出「详情」）
@Composable
private fun SnackbarMessage(
    message: String,
    expanded: Boolean,
    onPin: () -> Unit,
    onOverflowChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pinLabel = stringResource(R.string.snackbar_pin_action)
    val scrollState = rememberScrollState()
    Text(
        text = message,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = if (expanded) Int.MAX_VALUE else SnackbarCollapsedMaxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { onOverflowChange(it.hasVisualOverflow) },
        modifier = modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = pinLabel,
                onClick = onPin,
            )
            .padding(
                start = Dimens.snackbarTextHPadding,
                end = Dimens.snackbarTextEndReserve,
                top = Dimens.snackbarTextVPadding,
                bottom = Dimens.snackbarTextVPadding,
            )
            .then(
                if (expanded) {
                    Modifier
                        .heightIn(max = Dimens.snackbarExpandedMaxHeight)
                        .verticalScroll(scrollState)
                } else {
                    Modifier
                },
            ),
    )
}

// 底部动作行：右对齐「详情 / 收起」，固定态左侧补「已固定」标记；
// 不用整条可点展开（会与「点条身 = 固定」抢点击域）
@Composable
private fun SnackbarFooter(
    pinned: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = Dimens.snackbarTextHPadding,
                end = Dimens.snackbarTextEndReserve,
                bottom = Dimens.snackbarFooterBottomPadding,
            ),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pinned) {
            Text(
                text = stringResource(R.string.snackbar_pinned),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(end = Dimens.snackbarFooterGap),
            )
        }
        Text(
            text = stringResource(if (expanded) R.string.snackbar_collapse else R.string.snackbar_detail),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier
                .clip(RoundedCornerShape(Dimens.snackbarCornerRadius))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onToggleExpanded,
                )
                .padding(
                    horizontal = Dimens.snackbarFooterActionHPadding,
                    vertical = Dimens.snackbarFooterActionVPadding,
                ),
        )
    }
}

// 提示条右上角关闭钮：圆 + 同系描边 + tint 图标；无涟漪，点按即收条
@Composable
private fun SnackbarCloseButton(
    onClick: () -> Unit,
    tint: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.common_close)
    Box(
        modifier = modifier
            .size(Dimens.snackbarCloseSize)
            .clip(CircleShape)
            .border(Dimens.snackbarGlassBorderWidth, borderColor, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(Dimens.snackbarCloseIconSize),
        )
    }
}
