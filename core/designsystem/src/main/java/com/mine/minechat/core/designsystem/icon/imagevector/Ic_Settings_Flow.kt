package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·流程图（上节点 + 分叉连线 + 双下节点，stroke 1.5 风格；自绘，无外条 SVG 源）。
// 几何约定：24 栅格、内容最长边 ≤18、圆角方节点（角半径 1.4）+ 圆头连线——语义 = 流程分叉。
internal val Ic_Settings_Flow: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Flow",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            roundedRect(left = 7.3f, top = 3.7f, right = 16.7f, bottom = 8.3f)
            roundedRect(left = 3.2f, top = 14.4f, right = 9.7f, bottom = 19.4f)
            roundedRect(left = 14.3f, top = 14.4f, right = 20.8f, bottom = 19.4f)
            // 顶节点底中点下行到分叉线，再分左右各自下行进下节点
            moveTo(12f, 8.3f)
            lineTo(12f, 11.5f)
            lineTo(6.45f, 11.5f)
            lineTo(6.45f, 14.4f)
            moveTo(12f, 11.5f)
            lineTo(17.55f, 11.5f)
            lineTo(17.55f, 14.4f)
        }
    }.build()
}

/** 圆角方（角半径 1.4，四角 quadTo；Ic_Settings_Voice 同款「path DSL 自绘」先例）。 */
private fun PathBuilder.roundedRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float = 1.4f) {
    moveTo(left + radius, top)
    lineTo(right - radius, top)
    quadTo(right, top, right, top + radius)
    lineTo(right, bottom - radius)
    quadTo(right, bottom, right - radius, bottom)
    lineTo(left + radius, bottom)
    quadTo(left, bottom, left, bottom - radius)
    lineTo(left, top + radius)
    quadTo(left, top, left + radius, top)
    close()
}
