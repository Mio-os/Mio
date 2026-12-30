package com.mine.mio.core.comfyeditor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.colorSwatchSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

private val WidgetMicroGap = 3.dp
private val WidgetInlineGap = 5.dp

private val CapsuleCorner = 13.dp
private val MultilineCorner = 8.dp
private val WidgetSidePadding = 10.dp
private val ExposedDotSize = 6.dp
private val ChevronIconSize = 11.dp

@Composable
internal fun NodeWidgetsColumn(widgets: List<CardWidget>, textScale: Float) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = WidgetSidePadding),
        verticalArrangement = Arrangement.spacedBy((WidgetRowGap * textScale).dp),
    ) {
        for (w in widgets) {
            when (w.kind) {
                WidgetKind.MULTILINE -> MultilineWidgetBox(w)
                WidgetKind.BOOLEAN -> BooleanWidgetRow(w)
                WidgetKind.CAPSULE -> CapsuleWidgetRow(w)
            }
        }
    }
}

@Composable
private fun CapsuleWidgetRow(widget: CardWidget) {
    val colors = MaterialTheme.styleColors.colorScheme
    val shape = MaterialTheme.mioShapes.shapeFor(CapsuleCorner)
    val widgetSurface = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
    val icons = LocalMioIconPack.current
    val shownValue = if (widget.isRandomSeed) "随机" else widget.value.ifBlank { "未选择" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(widget.height.dp)
            .surface(widgetSurface, shape)
            .clip(shape)
            .padding(horizontal = MaterialTheme.mioSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icons.resolve(MioIconKey.ChevronLeft),
            contentDescription = null,
            tint = MaterialTheme.textColors.tertiary,
            modifier = Modifier.size(ChevronIconSize),
        )
        Spacer(Modifier.width(WidgetMicroGap))
        if (widget.exposedKey != null) {
            Box(
                Modifier
                    .size(ExposedDotSize)
                    .surface(colorSwatchSurface(colors.primary), CircleShape), // geometric-primitive: ComfyUI exposed parameter indicator dot
            )
            Spacer(Modifier.width(MaterialTheme.mioSpacing.xs))
        }
        Text(
            text = widget.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(MaterialTheme.mioSpacing.s))
        Text(
            text = shownValue,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = if (widget.value.isBlank() && !widget.isRandomSeed) {
                MaterialTheme.textColors.tertiary
            } else {
                colors.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
        )
        Spacer(Modifier.width(WidgetMicroGap))
        Icon(
            imageVector = icons.resolve(MioIconKey.ChevronRight),
            contentDescription = null,
            tint = MaterialTheme.textColors.tertiary,
            modifier = Modifier.size(ChevronIconSize),
        )
    }
}

@Composable
private fun BooleanWidgetRow(widget: CardWidget) {
    val colors = MaterialTheme.styleColors.colorScheme
    val shape = MaterialTheme.mioShapes.shapeFor(CapsuleCorner)
    val widgetSurface = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
    val enabled = widget.value == "开启"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(widget.height.dp)
            .surface(widgetSurface, shape)
            .clip(shape)
            .padding(horizontal = MaterialTheme.mioSpacing.compact),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (widget.exposedKey != null) {
            Box(
                Modifier
                    .size(ExposedDotSize)
                    .surface(colorSwatchSurface(colors.primary), CircleShape), // geometric-primitive: ComfyUI exposed parameter indicator dot
            )
            Spacer(Modifier.width(MaterialTheme.mioSpacing.xs))
        }
        Text(
            text = widget.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = widget.value,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = if (enabled) colors.primary else MaterialTheme.textColors.tertiary,
        )
    }
}

@Composable
private fun MultilineWidgetBox(widget: CardWidget) {
    val colors = MaterialTheme.styleColors.colorScheme
    val shape = MaterialTheme.mioShapes.shapeFor(MultilineCorner)
    val widgetSurface = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(widget.height.dp)
            .surface(widgetSurface, shape)
            .clip(shape)
            .padding(horizontal = MaterialTheme.mioSpacing.s, vertical = MaterialTheme.mioSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(WidgetMicroGap),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(WidgetInlineGap)) {
            if (widget.exposedKey != null) {
                Box(
                    Modifier
                        .size(ExposedDotSize)
                        .surface(colorSwatchSurface(colors.primary), CircleShape), // geometric-primitive: ComfyUI exposed parameter indicator dot
                )
            }
            Text(
                text = widget.exposedKey?.let { "${widget.label} · $it" } ?: widget.label,
                style = MaterialTheme.typography.labelSmall,
                color = if (widget.exposedKey != null) colors.primary else MaterialTheme.textColors.tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = widget.value.ifBlank { widget.name },
            style = MaterialTheme.typography.bodySmall,
            color = if (widget.value.isBlank()) MaterialTheme.textColors.tertiary else colors.onSurface,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun NodeWidgetsPreview() {
    MioTheme(darkTheme = true) {
        Column(Modifier.surface(pageCanvasSurface(MaterialTheme.styleColors.colorScheme.surfaceContainerHigh), RectangleShape).padding(12.dp)) {
            NodeWidgetsColumn(
                widgets = listOf(
                    CardWidget("steps", "步数", "20", WidgetKind.CAPSULE, null, false, 0f, 26f),
                    CardWidget("text", "提示词", "a cozy anime room", WidgetKind.MULTILINE, "prompt", false, 31f, 76f),
                ),
                textScale = 1f,
            )
        }
    }
}
