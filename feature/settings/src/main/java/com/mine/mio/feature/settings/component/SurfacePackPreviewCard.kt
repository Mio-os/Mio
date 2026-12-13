package com.mine.mio.feature.settings.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalInsideGlassSurface
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.feature.settings.R
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.roundToInt

private val previewBubbleCorner = 16.dp
private val previewCodeCorner = 10.dp
private val previewBubblePadH = 14.dp
private val previewBubblePadV = 10.dp
private val previewCodePadH = 10.dp
private val previewCodePadV = 6.dp
private val previewOuterPadding = 16.dp
private val previewRowGap = 10.dp

private val BaseKindSlideOrder = listOf(
    SurfaceBaseKind.Solid,
    SurfaceBaseKind.Grain,
    SurfaceBaseKind.Glass,
)

@Composable
internal fun SurfaceBaseKindChip(
    current: SurfaceBaseKind,
    onSelect: (SurfaceBaseKind) -> Unit,
) {
    SlideSelectChip(
        order = BaseKindSlideOrder,
        current = current,
        onSelect = onSelect,
        label = { kind ->
            stringResource(
                when (kind) {
                    SurfaceBaseKind.Solid -> R.string.settings_item_surface_style_plain
                    SurfaceBaseKind.Grain -> R.string.settings_item_surface_style_texture
                    SurfaceBaseKind.Glass -> R.string.settings_item_surface_style_glass
                },
            )
        },
    )
}

internal fun formatSurfacePackSummary(recipe: SurfacePackRecipe): String {
    val kind = when (recipe.baseKind) {
        SurfaceBaseKind.Solid -> "纯色"
        SurfaceBaseKind.Grain -> "质感"
        SurfaceBaseKind.Glass -> "玻璃"
    }
    val opacityPct = (recipe.opacity * 100f).roundToInt()
    val borderPct = (recipe.borderOpacity * 100f).roundToInt()
    val detail = when (recipe.baseKind) {
        SurfaceBaseKind.Solid -> "不透明度 $opacityPct%"
        SurfaceBaseKind.Grain -> "不透明度 $opacityPct% · 颗粒 ${(recipe.grainOpacity * 100f).roundToInt()}%"
        SurfaceBaseKind.Glass -> "叠色 $opacityPct% · 模糊 ${recipe.blurPx.roundToInt()}dp"
    }
    return "$kind · $detail · 描边 $borderPct%"
}

// 材质包实时预览卡：直接驱动真实 SurfaceEngine + HazeState + Modifier.surface，所见即所得
@Composable
internal fun SurfacePackPreviewCard(
    recipe: SurfacePackRecipe,
    modifier: Modifier = Modifier,
) {
    val styleKit = LocalMioStyleKit.current
    val previewEngine = rememberSurfaceEngine(activePack = recipe, styleKit = styleKit)
    val hazeState = rememberHazeState()
    val scheme = MaterialTheme.colorScheme
    val containerShape = RoundedCornerShape(styleKit.shapes.groupOuterCorner)
    val bubbleShape = RoundedCornerShape(previewBubbleCorner)
    val codeShape = RoundedCornerShape(previewCodeCorner)
    val backdropBrush = Brush.linearGradient(
        colors = listOf(
            scheme.primaryContainer,
            scheme.secondaryContainer,
            scheme.surfaceContainerHighest,
        ),
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(containerShape),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(backdropBrush)
                .hazeSource(hazeState),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(previewOuterPadding),
            verticalArrangement = Arrangement.spacedBy(previewRowGap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                val userStyle = previewEngine.surface(SurfaceSlot.UserBubble, hazeState)
                Box(
                    modifier = Modifier
                        .surface(userStyle, bubbleShape, hazeState)
                        .padding(horizontal = previewBubblePadH, vertical = previewBubblePadV),
                ) {
                    Text(
                        text = "看看当前材质的层次效果",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onPrimaryContainer,
                    )
                }
            }
            val assistantStyle = previewEngine.surface(SurfaceSlot.AssistantBubble, hazeState)
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .surface(assistantStyle, bubbleShape, hazeState)
                    .padding(horizontal = previewBubblePadH, vertical = previewBubblePadV),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Text(
                    text = "外层气泡走当前材质配方，内嵌槽自动避开二次模糊：",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.primary,
                )
                CompositionLocalProvider(LocalInsideGlassSurface provides previewEngine.isGlass) {
                    val codeStyle = previewEngine.surface(SurfaceSlot.CodeBlock, hazeState)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surface(codeStyle, codeShape, hazeState)
                            .padding(horizontal = previewCodePadH, vertical = previewCodePadV),
                    ) {
                        Text(
                            text = formatSurfacePackSummary(recipe),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.textColors.secondary,
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SurfacePackPreviewCardPreview() {
    MioTheme {
        SurfacePackPreviewCard(
            recipe = SurfacePackRecipes.Grain,
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
