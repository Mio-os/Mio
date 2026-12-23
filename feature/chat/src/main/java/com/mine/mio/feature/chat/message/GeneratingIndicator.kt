package com.mine.mio.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.mioSpacing

// 生成中指示器尺寸（28dp）
private val SpinnerSize = 28.dp
private const val IndicatorTransitionMillis = 160
internal const val GeneratingIndicatorTag = "generating-indicator"

// 在尾项下面的既有留白绘制。进出时不增减列表项，也不改变尾项高度。
@Composable
internal fun TailGeneratingIndicator(
    visible: Boolean,
    retryLabel: String?,
    statusLabel: String? = null,
    skipInitialEnter: Boolean = false,
) {
    // 懒创建转正（null → realSessionId）时指示器已在上一槽位显现，新槽位首帧直接落位可见，避免再次淡入闪烁。
    val visibility = remember { MutableTransitionState(visible && skipInitialEnter) }
    visibility.targetState = visible
    AnimatedVisibility(
        visibleState = visibility,
        enter = scaleIn(tween(IndicatorTransitionMillis), initialScale = 0.7f) + fadeIn(tween(IndicatorTransitionMillis)),
        exit = fadeOut(tween(IndicatorTransitionMillis)),
        modifier = Modifier.fillMaxWidth().layout { measurable, constraints ->
            val child = measurable.measure(constraints.copy(minWidth = 0))
            val gap = Dimens.spacingM.roundToPx()
            layout(constraints.maxWidth, 0) { child.placeRelative((constraints.maxWidth - child.width) / 2, gap) }
        },
    ) {
        GeneratingIndicator(retryLabel = retryLabel, statusLabel = statusLabel)
    }
}

// 生成中指示器：仅响应等待模型首字（纯转圈）、前台触顶压缩阻塞态（副色文案）与网络瞬态重试（红字原因）；
// 普通思考/工具/钩子过程交由 LiveExecutionPill 与 ProcessExecutionSheet 承载，不污染本指示器。
@Composable
fun GeneratingIndicator(
    retryLabel: String? = null,
    statusLabel: String? = null,
    modifier: Modifier = Modifier,
) {
    val label = retryLabel ?: statusLabel
    val isError = retryLabel != null
    if (label == null) {
        ContainedLoadingIndicator(
            modifier = modifier.size(SpinnerSize).testTag(GeneratingIndicatorTag),
            // 去掉容器背景圆，只留扫动弧；弧色跟随主题主色
            containerColor = Color.Transparent,
            indicatorColor = MaterialTheme.colorScheme.primary,
        )
    } else {
        Row(
            modifier = modifier.height(SpinnerSize).testTag(GeneratingIndicatorTag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm),
        ) {
            ContainedLoadingIndicator(
                modifier = Modifier.size(SpinnerSize),
                containerColor = Color.Transparent,
                indicatorColor = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (isError) MaterialTheme.textColors.danger else MaterialTheme.textColors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GeneratingIndicatorPreview() {
    MioTheme {
        Column {
            GeneratingIndicator()
            GeneratingIndicator(statusLabel = "正在压缩上下文…")
            GeneratingIndicator(retryLabel = "正在重试 2/3 · 429 请求过频")
        }
    }
}
