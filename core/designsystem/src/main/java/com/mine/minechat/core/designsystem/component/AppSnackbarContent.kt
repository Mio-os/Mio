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
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack

/**
 * 提示条本体：满宽横条（宽度由宿主 modifier 给足），文字左对齐 bodyLarge。
 * 走表面风格层语义双槽（theme/style snackbarSuccess/snackbarError），值结构对拍 Sonner 0.4.0 richColors
 * （ToastColors 三件套）：底 = ExtendColors 档1（浅=粉彩近纸 / 暗=语义染黑，明暗镜像自动成对）作噪点宿主 +
 * 档2 同系描边 + [Dimens.snackbarElevation] 投影（由 Modifier.surface 装配）；字色 = 语义饱和档（组件直读
 * [MaterialTheme.extendColors]，Tag 同例）：绿 green7 / 红 red6——同档号通吃明暗，槽恒 MineSolid（玻璃线退出），
 * [glassBlur] 只选风格包。整条不再加 error 左竖条（底色已分级语义）。
 *
 * **折叠 / 详情 / 固定（2026-10-31 用户拍板）**：
 * - 收起态最多 [SnackbarCollapsedMaxLines] 行 + ellipsis；**只在真被截断时**右下角出「详情」
 *   （没超行数不出，避免点了看到一模一样全文）；
 * - 展开态限高 [Dimens.snackbarExpandedMaxHeight] + 内部竖向滚动（长堆栈不进屏幕糊脸），按钮变「收起」；
 * - 点条身 = 固定（[onPin]），固定态 footer 显示「已固定」；只有右上叉号能关；
 * - 收起/展开的高度变化由条内 `Column.animateContentSize` 补间（ui-rules §3.9：动画住在拥有圆角的 Surface 内侧）。
 *
 * 与宿主拆分同文件（AppSnackbar.kt 撞 300 硬门）：本文件只放「条子长什么样」，
 * 宿主（放哪、怎么进出场、inset 怎么避让、计时策略）留在 AppSnackbar.kt；跨文件可见故为 internal。
 */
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
    val pack = surfaceStylePack(glassBlur)
    val style = when (type) {
        AppSnackbarType.Success -> pack.snackbarSuccess
        AppSnackbarType.Error -> pack.snackbarError
    }
    // 字色：语义饱和档（明暗镜像自动取对值——浅=深字压粉彩底、暗=亮字压染黑底，对齐 Sonner #008A2E/#E60000 ↔ #59F3A6/#FF9EA1 区间）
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
        // Surface 只做壳；填充/描边/投影全由 Modifier.surface 装配（噪点底 + 语义字色）
        color = Color.Transparent,
        contentColor = contentColor,
    ) {
        // 高度动画挂在内侧：圆角/描边由 Surface 拥有，补间只能发生在它里面（ui-rules §3.9 第 1 条）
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

/**
 * 正文：收起态 [SnackbarCollapsedMaxLines] 行、展开态全文。
 * 点按整块 = 固定提示（[onPin]）；展开时外包限高滚动区（[Dimens.snackbarExpandedMaxHeight]）。
 * 溢出判定走 `onTextLayout.hasVisualOverflow`（**真截断**才出「详情」，不是按字数猜）。
 */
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

/**
 * 底部动作行：右对齐「详情 / 收起」，固定态左侧补一个「已固定」标记。
 *
 * 为什么不用整条可点展开：整条可点会与「点条身 = 固定」抢同一个点击域，且展开按钮不可发现；
 * 显式按钮是 elegant_toast `Show more` 的同款形态（2026-10-31 文档对拍结论）。
 */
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

/**
 * 提示条右上角关闭钮（对拍 Sonner `ToastCloseButton` 值结构：圆 + 描边 + tint 图标 + 角位偏移）：
 * [Dimens.snackbarCloseSize] 圆 + 1dp 同系描边（取条子 [borderColor]）+ [AppIcons.Close]（tint = 语义字色）。
 * 无涟漪（涟漪会跟噪点底打架）；点按即收条，走宿主既有 150ms 退场动画。
 */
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
