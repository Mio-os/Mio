package com.mine.mio.core.tools.local.webgrab

import android.content.Context
import com.mine.mio.core.domain.tool.Tool

// Android 端网页抓取工具组装配：复用 core:tools 的 urlContentTools 与 WebGrabTextPipeline，
// 注入无界面 WebView 抓取引擎（单实例、单串行闸）。
fun webGrabTools(context: Context): List<Tool> {
    val appContext = context.applicationContext
    val engine = lazy { WebGrabEngine(appContext, WebGrabTextPipeline.loadTurndown()) }
    return urlContentTools { engine.value }
}
