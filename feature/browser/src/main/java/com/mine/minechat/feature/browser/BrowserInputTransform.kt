package com.mine.minechat.feature.browser

/** The two local unit axes expressed in root coordinates; translation is handled by Compose. */
internal data class BrowserInputTransform(val xx: Float, val xy: Float, val yx: Float, val yy: Float) {
    fun inverse(): BrowserInputTransform {
        val determinant = xx * yy - xy * yx
        return BrowserInputTransform(yy / determinant, -xy / determinant, -yx / determinant, xx / determinant)
    }

    fun map(x: Float, y: Float): Pair<Float, Float> = Pair(xx * x + xy * y, yx * x + yy * y)
}
