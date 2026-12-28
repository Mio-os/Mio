package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

private val valuePillPadH = 10.dp
private val valuePillPadV = 4.dp
private val valuePillDotSize = 4.dp

// 值胶囊：设置类行尾「当前值」的唯一件——委托当前 StylePack 的 controlRenderer.ValuePill 渲染。
@Composable
fun ValuePill(text: String, modifier: Modifier = Modifier) {
    LocalMioStyleKit.current.controlRenderer.ValuePill(text = text, modifier = modifier)
}

@Composable
internal fun DefaultValuePill(
    text: String,
    modifier: Modifier = Modifier,
    showAccentDot: Boolean = false,
) {
    val engine = LocalSurfaceEngine.current
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        modifier = modifier
            .surface(engine.surface(SurfaceSlot.Badge, null), pillShape)
            .padding(horizontal = valuePillPadH, vertical = valuePillPadV),
    ) {
        if (showAccentDot) {
            Box(
                modifier = Modifier
                    .size(valuePillDotSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = engine.badgeContentColor(MaterialTheme.colorScheme.primary),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ValuePillPreview() {
    MioTheme {
        Box(modifier = Modifier.padding(Dimens.spacingL)) {
            ValuePill(text = "跟随系统")
        }
    }
}
