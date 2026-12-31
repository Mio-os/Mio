package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 微光占位块唯一 A 类门面（派发至 StylePack.compositeRenderer.ShimmerBox）。
@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
) {
    LocalMioStyleKit.current.compositeRenderer.ShimmerBox(
        modifier = modifier,
        shape = shape,
    )
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun ShimmerBoxPreview() {
    MioTheme {
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
        )
    }
}
