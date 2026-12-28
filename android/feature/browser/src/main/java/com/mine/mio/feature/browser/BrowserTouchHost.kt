package com.mine.mio.feature.browser

import android.content.Context
import android.graphics.Matrix
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout

// Compose 的 pointerInteropFilter 只平移 MotionEvent，不会逆变换 graphicsLayer 缩放；
// 在原生视图边界做一次矩阵求逆（覆盖多指缩放与历史采样点），确保等比小窗内触摸精准命中。
internal class BrowserTouchHost(context: Context, view: WebView) : FrameLayout(context) {
    private val inverse = Matrix()
    private var transform = BrowserInputTransform(1f, 0f, 0f, 1f)
    private val values = FloatArray(9).apply { this[8] = 1f }

    init {
        (view.parent as? ViewGroup)?.removeView(view)
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun updateTransform(value: BrowserInputTransform) {
        if (transform == value) return
        transform = value
        val inverted = value.inverse()
        values[0] = inverted.xx
        values[1] = inverted.xy
        values[3] = inverted.yx
        values[4] = inverted.yy
        inverse.setValues(values)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = transformed(event, false)
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean = transformed(event, true)

    private fun transformed(event: MotionEvent, generic: Boolean): Boolean {
        if (inverse.isIdentity) {
            return if (generic) super.dispatchGenericMotionEvent(event) else super.dispatchTouchEvent(event)
        }
        val local = MotionEvent.obtain(event)
        return try {
            local.transform(inverse)
            if (generic) super.dispatchGenericMotionEvent(local) else super.dispatchTouchEvent(local)
        } finally {
            local.recycle()
        }
    }
}
