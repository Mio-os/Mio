package com.mine.mio.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.chat.R

// FAB 尺寸：40dp 圆（M3 small FAB 档）/ 图标 24dp
private val jumpFabSize = 40.dp
private const val JumpFabTransitionMillis = 180
private const val JumpFabScaleFraction = 0.6f

// 「回到底部」悬浮 FAB：离底时浮现、回底淡出；点击执行回底指令。
@Composable
internal fun JumpToBottomFab(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val instant = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val pillShape = MaterialTheme.mioShapes.pill
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (instant) {
            EnterTransition.None
        } else {
            fadeIn(mioTween(JumpFabTransitionMillis)) +
                scaleIn(mioTween(JumpFabTransitionMillis), initialScale = JumpFabScaleFraction)
        },
        exit = if (instant) {
            ExitTransition.None
        } else {
            fadeOut(mioTween(JumpFabTransitionMillis)) +
                scaleOut(mioTween(JumpFabTransitionMillis), targetScale = JumpFabScaleFraction)
        },
    ) {
        Box(
            modifier = Modifier
                .size(jumpFabSize)
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Pill), pillShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(pillShape)
                    .clickable(role = Role.Button, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.ScrollToBottom),
                    contentDescription = stringResource(R.string.chat_scroll_to_bottom),
                    tint = MaterialTheme.styleColors.colorScheme.onSurface,
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun JumpToBottomFabPreview() {
    MioTheme {
        JumpToBottomFab(visible = true, onClick = {})
    }
}
