package com.mine.minechat.feature.logcat

import android.net.Uri
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.StateFlow

// 薄壳 VM：录制本体在 app 级单例 [LogcatRecorder]，只做状态透传 + 用户动作转发
class LogcatViewModel(private val recorder: LogcatRecorder) : ViewModel() {

    val uiState: StateFlow<LogcatUiState> = recorder.uiState

    fun onStartClick() = recorder.start()

    fun onStopClick() = recorder.stop()

    // 清理本轮记录（删缓存文件 + 清空界面行，回未开始态）
    fun onClearClick() = recorder.clear()

    // SAF 回调透传：导出写结果经 onResult 回吐给 Screen 弹提示条
    fun onExportUriReceived(uri: Uri, onResult: (Boolean) -> Unit = {}) =
        recorder.exportTo(uri, onResult)
}
