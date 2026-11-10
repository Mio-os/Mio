package com.mine.minechat.feature.settings.component

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.style.ColorSpec
import com.mine.minechat.core.designsystem.theme.style.FillSpec
import com.mine.minechat.core.designsystem.theme.style.ImageSource
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.SurfaceSpec
import com.mine.minechat.core.designsystem.theme.style.resolveSurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.schemeSlotColor
import com.mine.minechat.core.designsystem.theme.style.solidColor
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.feature.settings.R

// 材质填充编辑器（P5）：方法选择 + 参数 + 实时预览。
// spec = null = 「跟随默认」态（仅全局档展示该项；槽位的跟随默认由外层删除覆盖表达）。
@Composable
internal fun MaterialSpecEditor(
    spec: SurfaceSpec?,
    onSpecChange: (SurfaceSpec?) -> Unit,
    showFollowDefault: Boolean,
) {
    val fill = spec?.fill
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FillMethodRow(fill, showFollowDefault, onSpecChange)
        when (fill) {
            is FillSpec.Solid -> ColorPaletteRow(
                label = stringResource(R.string.material_color),
                selected = (fill.color as? ColorSpec.Scheme)?.slot,
                onSelect = { onSpecChange(SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(it), fill.alpha))) },
            )
            is FillSpec.Gradient -> {
                val start = (fill.colors.getOrNull(0) as? ColorSpec.Scheme)?.slot
                val end = (fill.colors.getOrNull(1) as? ColorSpec.Scheme)?.slot
                val fallbackStart = start ?: SchemeColorSlot.PrimaryContainer
                val fallbackEnd = end ?: SchemeColorSlot.SurfaceContainerHigh
                ColorPaletteRow(
                    label = stringResource(R.string.material_gradient_start),
                    selected = start,
                    onSelect = { onSpecChange(gradientSpec(it, fallbackEnd, fill.angleDeg)) },
                )
                ColorPaletteRow(
                    label = stringResource(R.string.material_gradient_end),
                    selected = end,
                    onSelect = { onSpecChange(gradientSpec(fallbackStart, it, fill.angleDeg)) },
                )
                LabeledSlider(
                    label = stringResource(R.string.material_angle),
                    valueText = "${fill.angleDeg.toInt()}°",
                    value = fill.angleDeg,
                    valueRange = 0f..360f,
                    onValueChange = { onSpecChange(gradientSpec(fallbackStart, fallbackEnd, it)) },
                )
            }
            is FillSpec.Image -> ImageParamsRow(fill, onSpecChange)
            FillSpec.None, null -> Unit
        }
        if (spec != null) {
            PreviewBox(spec)
        }
    }
}

// 方法行：跟随默认 / 无色 / 纯色 / 渐变 / 图片——单行横向滑动，不折行不被压缩
@Composable
private fun FillMethodRow(
    fill: FillSpec?,
    showFollowDefault: Boolean,
    onSpecChange: (SurfaceSpec?) -> Unit,
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showFollowDefault) {
            FilterChip(
                selected = fill == null,
                onClick = { onSpecChange(null) },
                label = { Text(stringResource(R.string.material_follow_default)) },
            )
        }
        FilterChip(
            selected = fill is FillSpec.None,
            onClick = { onSpecChange(SurfaceSpec(fill = FillSpec.None)) },
            label = { Text(stringResource(R.string.material_fill_none)) },
        )
        FilterChip(
            selected = fill is FillSpec.Solid,
            onClick = { onSpecChange(SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer)))) },
            label = { Text(stringResource(R.string.material_fill_solid)) },
        )
        FilterChip(
            selected = fill is FillSpec.Gradient,
            onClick = { onSpecChange(gradientSpec(SchemeColorSlot.PrimaryContainer, SchemeColorSlot.SurfaceContainerHigh, 90f)) },
            label = { Text(stringResource(R.string.material_fill_gradient)) },
        )
        FilterChip(
            selected = fill is FillSpec.Image,
            onClick = { onSpecChange(SurfaceSpec(fill = FillSpec.Image(ImageSource.Uri("")))) },
            label = { Text(stringResource(R.string.material_fill_image)) },
        )
    }
}

// 主题槽位色板：圆点一排，选中描环
@Composable
private fun ColorPaletteRow(
    label: String,
    selected: SchemeColorSlot?,
    onSelect: (SchemeColorSlot) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaletteSlots.forEach { slot ->
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        // 色板展示主题槽位本身：纯内联，不吃全局档
                        .background(schemeSlotColor(slot))
                        .then(
                            if (slot == selected) {
                                Modifier.border(2.dp, Color.Black.copy(alpha = 0.6f), CircleShape)
                            } else {
                                Modifier
                            },
                        )
                        .clickable { onSelect(slot) },
                )
            }
        }
    }
}

// 图片参数：选图按钮 + 压暗遮罩滑条
@Composable
private fun ImageParamsRow(fill: FillSpec.Image, onSpecChange: (SurfaceSpec?) -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            onSpecChange(SurfaceSpec(fill = fill.copy(source = ImageSource.Uri(uri.toString()))))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = false,
            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            label = { Text(stringResource(R.string.material_pick_image)) },
        )
        LabeledSlider(
            label = stringResource(R.string.material_overlay),
            valueText = "${(fill.overlayAlpha * 100).toInt()}%",
            value = fill.overlayAlpha,
            valueRange = 0f..1f,
            onValueChange = { onSpecChange(SurfaceSpec(fill = fill.copy(overlayAlpha = it))) },
        )
    }
}

// 实时预览：走与生产同一条 Spec→Style→surface 链
@Composable
private fun PreviewBox(spec: SurfaceSpec) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = stringResource(R.string.material_preview), style = MaterialTheme.typography.labelMedium)
        val shape = RoundedCornerShape(12.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .surface(resolveSurfaceStyle(spec), shape),
            contentAlignment = Alignment.Center,
        ) {}
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Text(text = "$label $valueText", style = MaterialTheme.typography.labelMedium)
        Slider(value = value, valueRange = valueRange, onValueChange = onValueChange)
    }
}

private fun gradientSpec(start: SchemeColorSlot, end: SchemeColorSlot, angleDeg: Float) = SurfaceSpec(
    fill = FillSpec.Gradient(
        colors = listOf(ColorSpec.Scheme(start), ColorSpec.Scheme(end)),
        stops = listOf(0f, 1f),
        angleDeg = angleDeg,
    ),
)

private val PaletteSlots = listOf(
    SchemeColorSlot.PrimaryContainer,
    SchemeColorSlot.SecondaryContainer,
    SchemeColorSlot.TertiaryContainer,
    SchemeColorSlot.SurfaceContainerHigh,
    SchemeColorSlot.SurfaceContainer,
    SchemeColorSlot.SurfaceContainerLow,
    SchemeColorSlot.SurfaceBright,
    SchemeColorSlot.Error,
)
