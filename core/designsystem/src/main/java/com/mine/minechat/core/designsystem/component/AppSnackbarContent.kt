package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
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
 * 2026-10-26 与宿主拆分同文件（AppSnackbar.kt 撞 300 硬门）：本文件只放「条子长什么样」，
 * 宿主（放哪、怎么进出场、inset 怎么避让）留在 AppSnackbar.kt；跨文件可见故为 internal。
 */
@Composable
internal fun AppSnackbarContent(
    message: String,
    type: AppSnackbarType,
    glassBlur: Boolean,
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
    Surface(
        modifier = modifier.surface(style, shape),
        shape = shape,
        // Surface 只做壳；填充/描边/投影全由 Modifier.surface 装配（噪点底 + 语义字色）
        color = Color.Transparent,
        contentColor = contentColor,
    ) {
        // 右上角圆叉（对拍 Sonner showCloseButton；文字左对齐右侧留白区，长文案右侧避让 36dp）
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .weight(1f)
                    .padding(
                        start = Dimens.snackbarTextHPadding,
                        end = Dimens.snackbarTextEndReserve,
                        top = Dimens.snackbarTextVPadding,
                        bottom = Dimens.snackbarTextVPadding,
                    ),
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

@Preview(showBackground = true)
@Composable
private fun AppSnackbarHostPreview() {
    MineChatTheme {
        // 预填一条（show 非挂起，可在 remember 初始化时调用），静态预览即可见
        val state = remember { AppSnackbarState().apply { show("导入成功") } }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.spacingL),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AppSnackbarHost(state)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AppSnackbarErrorTopPreview() {
    MineChatTheme {
        val state = remember {
            AppSnackbarState().apply { show("网络连接超时，请检查后重试", AppSnackbarType.Error) }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.spacingL),
            contentAlignment = Alignment.TopCenter,
        ) {
            AppSnackbarHost(state, placement = AppSnackbarPlacement.Top)
        }
    }
}
