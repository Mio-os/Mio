package com.mine.minechat.feature.pets.model

/**
 * 屏幕点击坐标 → Live2D 场景注视方向（(0,0)=看正前，±1=满幅转头）。
 */
internal object PetGaze {
    data class Direction(val x: Float, val y: Float)

    fun direction(
        screenX: Float,
        screenY: Float,
        bodyLeft: Int,
        bodyTop: Int,
        bodyWidth: Int,
        bodyHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
    ): Direction? {
        if (screenWidth <= 0 || screenHeight <= 0 || bodyWidth <= 0 || bodyHeight <= 0) return null
        if (screenX <= 0f && screenY <= 0f) return null
        val sx = screenX.coerceIn(0f, screenWidth.toFloat())
        val sy = screenY.coerceIn(0f, screenHeight.toFloat())
        val cx = bodyLeft + bodyWidth / 2f
        val cy = bodyTop + bodyHeight / 2f
        val nx = ((sx - cx) / (screenWidth / 2f)).coerceIn(-1f, 1f)
        val ny = ((cy - sy) / (screenHeight / 2f)).coerceIn(-1f, 1f)
        return Direction(nx, ny)
    }
}
