package com.mine.mio.feature.browser

// 两个局部单位轴在根坐标系中的投影；平移由 Compose 处理，本类只负责缩放/旋转矩阵求逆。
internal data class BrowserInputTransform(val xx: Float, val xy: Float, val yx: Float, val yy: Float) {
    fun inverse(): BrowserInputTransform {
        val determinant = xx * yy - xy * yx
        if (determinant == 0f) return BrowserInputTransform(1f, 0f, 0f, 1f)
        return BrowserInputTransform(yy / determinant, -xy / determinant, -yx / determinant, xx / determinant)
    }

    fun map(x: Float, y: Float): Pair<Float, Float> = Pair(xx * x + xy * y, yx * x + yy * y)
}
