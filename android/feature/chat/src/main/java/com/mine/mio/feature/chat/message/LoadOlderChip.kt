package com.mine.mio.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioLoadingIndicator
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.chat.R

// 浮条尺寸（私有集中于此；公共尺寸见 core/designsystem/theme/Dimens.kt）
private val chipSpinnerSize = 16.dp
private val chipSpinnerStrokeWidth = 2.dp
private const val LoadOlderTransitionMillis = 160

// 「正在加载更早的消息」浮条：叠在列表顶部的胶囊，loadingOlder 期间出现。
// 用 overlay 而非列表项，避免往 LazyColumn 加 item 平移下标、破坏位置记忆与预取阈值；
// 加载指示器与胶囊形状全部服从当前 StylePack 控件与形状契约。
@Composable
internal fun LoadOlderChip(visible: Boolean, modifier: Modifier = Modifier) {
    val kit = LocalMioStyleKit.current
    val instant = LocalReducedMotion.current || kit.tokens.motion.paradigm == MotionParadigm.Instant
    AnimatedVisibility(
        visible = visible,
        enter = if (instant) EnterTransition.None else fadeIn(mioTween(LoadOlderTransitionMillis)),
        exit = if (instant) ExitTransition.None else fadeOut(mioTween(LoadOlderTransitionMillis)),
        modifier = modifier,
    ) {
        val pillShape = kit.tokens.shapes.pill
        Box(
            modifier = Modifier.surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Pill, null), pillShape),
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurfaceVariant) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                    modifier = Modifier.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
                ) {
                    MioLoadingIndicator(
                        size = chipSpinnerSize,
                        strokeWidth = chipSpinnerStrokeWidth,
                        color = MaterialTheme.styleColors.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.chat_loading_older),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LoadOlderChipPreview() {
    MioTheme {
        LoadOlderChip(visible = true)
    }
}
